package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-10 탈퇴 결과 조회. 접수 전에도 발급 시각과 소유자를 검증한다. */
@Component
@RequiredArgsConstructor
class WithdrawalReceipts {
    private final PersonalData data;
    private final JdbcClient jdbc;
    static final Duration WINDOW = Duration.ofDays(1);

    record Proof(String owner, Instant issued, String hash) {
        Instant expiresAt() {
            return issued.plus(WINDOW);
        }
    }

    String issue(String owner, Instant issued) {
        var sealed = data.seal("withdrawal_request", "receipt", "receipt_hash", issued + "|" + owner);
        return "wr_" + Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
    }

    Proof verify(@Nullable String token) {
        if (token == null || token.length() > 320 || !token.startsWith("wr_")) throw ACC_INVALID_REQUEST.failure();
        try {
            var bytes = Base64.getUrlDecoder().decode(token.substring(3));
            if (bytes.length <= 37
                    || bytes[0] != 1
                    || !token.equals(
                            "wr_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
                throw ACC_INVALID_REQUEST.failure();
            var value = data.open("withdrawal_request", "receipt", "receipt_hash", bytes);
            int split = value.indexOf('|');
            return new Proof(
                    value.substring(split + 1), Instant.parse(value.substring(0, split)), AccountInputs.digest(token));
        } catch (IllegalArgumentException | BusinessException | DateTimeException | IndexOutOfBoundsException invalid) {
            throw ACC_INVALID_REQUEST.failure();
        }
    }

    Optional<ApplyWithdrawal.Result> find(Proof proof) {
        try {
            return jdbc.sql("""
                SELECT withdrawal_id,status,reject_reason,accepted_at FROM withdrawal_request
                WHERE receipt_hash=? AND account_id=?
                """)
                    .params(proof.hash(), proof.owner())
                    .query((r, n) -> new ApplyWithdrawal.Result(
                            r.getString(1),
                            r.getString(2),
                            r.getString(3),
                            r.getTimestamp(4).toInstant()))
                    .optional();
        } catch (DataAccessException failure) {
            throw ACC_RESULT_UNCONFIRMED.failure();
        }
    }
}
