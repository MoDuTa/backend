package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.*;

/** F-ACC-10 탈퇴 결과 조회. 미접수와 원본 확인 실패를 구분한다. */
@Service
@RequiredArgsConstructor
public class FindWithdrawalResult {
    private final WithdrawalReceipts receipts;
    private final DatabaseTime time;

    public record Result(String status, @Nullable String rejectCategory, boolean canResubmit) {}

    public Result execute(@Nullable String receipt) {
        var proof = receipts.verify(receipt);
        try {
            var saved = receipts.find(proof);
            var now = time.now();
            var expires = saved.map(r -> r.acceptedAt().plus(WithdrawalReceipts.WINDOW))
                    .orElse(proof.expiresAt());
            if (!now.isBefore(expires)) return new Result("EXPIRED", null, false);
            return saved.map(r -> new Result(r.status(), r.rejectCategory(), false))
                    .orElseGet(() -> new Result("NOT_RECEIVED", null, true));
        } catch (DataAccessException failure) {
            throw ACC_RESULT_UNCONFIRMED.failure();
        }
    }
}
