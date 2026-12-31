package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.AccountInputs;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구 · API-ACC-80 인증 시작 */
@Service
@RequiredArgsConstructor
public class StartPhoneVerification {
    private final JdbcClient jdbc;
    private final SignupPhones phones;
    private final ChangePhoneProofs proofs;
    private final DatabaseTime time;
    private final StartPhoneChallenge challenges;

    public record Command(String phone, String purpose, String flowId, String bindingProof) {
        @Override
        public String toString() {
            return "PhoneVerification[redacted]";
        }
    }

    @Transactional
    public StartPhoneChallenge.Challenge execute(Command command) {
        String normal = AccountInputs.phone(command.phone());
        String purpose = command.purpose();
        String flow = CheckLookupPhone.requestId(command.flowId());
        String proof = command.bindingProof();
        if (proof == null || proof.isBlank() || !("CHANGE".equals(purpose) || "RECOVERY".equals(purpose)))
            throw ACC_INVALID_REQUEST.failure();
        boolean change = "CHANGE".equals(purpose);
        if (!change && !flow.equalsIgnoreCase(proof)) {
            // 변경용 증표를 제출한 경우는 목적 불일치다. 그 밖의 복구 참조는 UUID 형식을 검사한다.
            if (!proof.matches("[A-Za-z0-9_-]{43}")) CheckLookupPhone.requestId(proof);
            throw ACC_CODE_NOT_VERIFIED.failure();
        }

        String hash = AccountInputs.digest(change ? proof : flow);
        String flowHash = flowKey(purpose, flow);
        String proofHash = hash.substring(0, 32);
        var phone = phones.lock(normal);
        // 같은 절차에서 번호를 고쳐 재발급해도 유효한 요청은 하나만 남긴다.
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,1702))")
                .param(flowHash)
                .query()
                .singleRow();
        var subject = change ? proofs.lock(hash, flow) : null;
        Instant now = time.now();
        if (subject != null) {
            subject.requireValid(now);
            requireSameFlow(flowHash, proofHash, subject, now);
        }
        var request = challenges.prepare(normal, phone, purpose, now);
        jdbc.sql("""
                UPDATE phone_challenge SET invalidated_at=?,message_cipher=NULL
                WHERE purpose=? AND left(binding_hash,32)=? AND invalidated_at IS NULL AND used_at IS NULL
                """).params(Timestamp.from(now), purpose, flowHash).update();
        return challenges.store(
                request,
                flow,
                flowHash + proofHash,
                subject == null ? null : subject.account(),
                subject == null ? null : subject.version());
    }

    // 앞 128비트는 절차, 뒤 128비트는 변경 증표 또는 복구 절차 참조다.
    static String flowKey(String purpose, String flow) {
        return AccountInputs.digest(purpose + "/" + flow).substring(0, 32);
    }

    static String recoveryBinding(String flow) {
        return flowKey("RECOVERY", flow) + AccountInputs.digest(flow).substring(0, 32);
    }

    private void requireSameFlow(String flowHash, String proofHash, ChangePhoneProofs.Subject subject, Instant now) {
        // 소셜을 거치지 않은 증표도 최초 발급에서 정한 절차에만 쓴다. 두 증표 모두 10분 미만 유효하다.
        if (jdbc.sql("""
                SELECT EXISTS (SELECT FROM phone_challenge
                  WHERE purpose='CHANGE' AND created_at>:since AND (
                      (right(binding_hash,32)=:proof AND left(binding_hash,32)<>:flow)
                      OR (left(binding_hash,32)=:flow AND (account_id,credential_version)
                        IS DISTINCT FROM (:account,:version))))
                """)
                .param("proof", proofHash)
                .param("flow", flowHash)
                .param("account", subject.account())
                .param("version", subject.version())
                .param("since", Timestamp.from(now.minusSeconds(600)))
                .query(Boolean.class)
                .single()) throw ACC_CODE_NOT_VERIFIED.failure();
    }
}
