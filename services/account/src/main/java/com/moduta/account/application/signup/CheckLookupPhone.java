package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.client.OctomoClient;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-06 시민 비밀번호 재설정, F-ACC-30 이관 회원 첫 로그인, F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구, F-ACC-36 시민 아이디 찾기 문자 확인. 조회 전후에 같은 요청이 유효한지 확인한다. */
@Service
@RequiredArgsConstructor
public class CheckLookupPhone {
    private final JdbcClient jdbc;
    private final SmsInstallation installation;
    private final PersonalData data;
    private final OctomoClient octomo;
    private final TransactionTemplate tx;

    public record Result(String result, Instant expiresAt) {}

    private record Challenge(
            String purpose,
            String key,
            long version,
            String binding,
            byte[] cipher,
            Instant expiresAt,
            boolean expired,
            boolean unusable,
            boolean verified) {
        boolean requiresFlow() {
            return purpose.equals("CHANGE") || purpose.equals("RECOVERY");
        }

        boolean matchesFlow(String id, @Nullable String flow) {
            if (!requiresFlow()) return flow == null || flow.equals(id);
            if (flow == null) throw ACC_INVALID_REQUEST.failure();
            if (purpose.equals("RECOVERY")) return binding.equals(StartPhoneVerification.recoveryBinding(flow));
            return binding.startsWith(StartPhoneVerification.flowKey(purpose, flow));
        }

        @Override
        public String toString() {
            return "Challenge[redacted]";
        }
    }

    static String requestId(String id) {
        if (id == null || !id.matches("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}"))
            throw ACC_INVALID_REQUEST.failure();
        return id.toLowerCase(Locale.ROOT);
    }

    public Result execute(String verificationId, @Nullable String flowId) {
        return check(verificationId, flowId, false);
    }

    Result firstLogin(String id) {
        return check(id, null, true);
    }

    private Result check(String verificationId, @Nullable String flowId, boolean firstLogin) {
        String id = requestId(verificationId);
        String flow = flowId == null ? null : requestId(flowId);
        if (!firstLogin) installation.accept(id, SmsInstallation.Step.CHECK, "");
        var request = tx.<Optional<Challenge>>execute(s -> {
                    var row = load(id, firstLogin);
                    if (row == null) return Optional.empty();
                    if (row.matchesFlow(id, flow)) return Optional.of(row);
                    // R-ACC-04. 발급한 절차와 다른 증빙만 세고 5회째 무효화는 DB 트리거가 맡는다.
                    if (!row.verified() && !row.unusable())
                        jdbc.sql(
                                        "UPDATE phone_challenge SET attempt_count=attempt_count+1 WHERE challenge_id=? AND expires_at>clock_timestamp()")
                                .param(id)
                                .update();
                    return Optional.empty();
                })
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        if (request.unusable() || request.verified()) return status(request);
        var parts = data.open("phone_challenge", id, "message_cipher", request.cipher())
                .split("\n", 2);
        if (parts.length != 2
                || !data.digest("phone", request.version(), parts[0]).equals(request.key())
                // RESET의 회원·상태·자격 결합값은 문자 확인 결과에 노출하지 않고 API-ACC-14에서 대조한다.
                || (request.purpose().equals("FIND_ID")
                        && !AccountInputs.digest("FIND_ID/" + id + "/" + request.key())
                                .equals(request.binding()))) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        boolean arrived = octomo.arrived(parts[0], parts[1]);
        var result = tx.<Optional<Result>>execute(s -> {
            var current = load(id, firstLogin);
            if (current == null) return Optional.empty();
            if (!arrived || current.unusable() || current.verified()) return Optional.of(status(current));
            int count = jdbc.sql("""
                UPDATE phone_challenge SET verified_at=clock_timestamp(),message_cipher=NULL
                WHERE challenge_id=? AND purpose=? AND binding_hash=? AND used_at IS NULL
                AND verified_at IS NULL AND invalidated_at IS NULL AND expires_at>clock_timestamp()
                """)
                    .params(id, request.purpose(), request.binding())
                    .update();
            return count == 1 ? Optional.of(new Result("VERIFIED", current.expiresAt())) : Optional.empty();
        });
        return result.orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
    }

    private Result status(Challenge row) {
        return new Result(row.unusable() ? "CODE_UNUSABLE" : row.verified() ? "VERIFIED" : "PENDING", row.expiresAt());
    }

    private @Nullable Challenge load(String id, boolean firstLogin) {
        var row = jdbc.sql("""
            SELECT purpose,phone_key,phone_key_version,binding_hash,message_cipher,expires_at,
                expires_at<=clock_timestamp(),invalidated_at IS NOT NULL OR used_at IS NOT NULL,
                verified_at IS NOT NULL FROM phone_challenge WHERE challenge_id=? FOR UPDATE
            """)
                .param(id)
                .query((r, n) -> new Challenge(
                        r.getString(1),
                        r.getString(2),
                        r.getLong(3),
                        r.getString(4),
                        r.getBytes(5),
                        r.getTimestamp(6).toInstant(),
                        r.getBoolean(7),
                        r.getBoolean(8),
                        r.getBoolean(9)))
                .optional()
                .orElse(null);
        if (row == null) return null;
        // API-ACC-17 전용 경로에서는 다른 목적의 인증을 조회하거나 확인하지 않는다.
        boolean allowed = switch (row.purpose()) {
            case "FIRST_LOGIN" -> true;
            case "RESET", "FIND_ID", "CHANGE", "RECOVERY" -> !firstLogin;
            default -> false;
        };
        if (!allowed) throw ACC_INVALID_REQUEST.failure();
        if (!row.expired()) return row;
        if (!row.unusable())
            jdbc.sql("UPDATE phone_challenge SET invalidated_at=clock_timestamp() WHERE challenge_id=?")
                    .param(id)
                    .update();
        return null;
    }
}
