package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.client.*;
import com.moduta.common.core.error.RemoteCallException;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.*;
import org.springframework.web.client.RestClientException;

/** F-ACC-09 시민 회원 탈퇴 S3. 명시된 승인과 업무 거절만 최종 판정으로 사용한다. */
@Component
@RequiredArgsConstructor
class WithdrawalLocks {
    private final RentalWithdrawalClient rental;
    private final BillingWithdrawalClient billing;

    record Verdict(String result, @Nullable String category) {}

    static final Verdict APPROVED = new Verdict("APPROVED", null);
    static final Verdict UNKNOWN = new Verdict("UNKNOWN", null);

    private static Verdict rejected(String code) {
        return new Verdict("REJECTED", code);
    }

    Verdict call(String service, String owner, String id, Instant accepted) {
        String key = owner + ":" + id;
        try {
            if ("RENTAL".equals(service)) {
                var response = rental.lock(key, new RentalWithdrawalClient.Request(owner, id, accepted));
                return response == null ? UNKNOWN : rentalResult(response.data());
            }
            var response = billing.lock(key, new BillingWithdrawalClient.Request(owner, id, accepted));
            return response == null ? UNKNOWN : billingResult(response.data());
        } catch (RemoteCallException | RestClientException e) {
            return UNKNOWN;
        }
    }

    private static Verdict rentalResult(RentalWithdrawalClient.@Nullable Reply r) {
        if (r == null || r.isFinal() == null) return UNKNOWN;
        if ("LOCKED".equals(r.result()) && r.rejectCode() == null && r.lockedAt() != null && !r.isFinal())
            return APPROVED;
        if ("REJECTED".equals(r.result())
                && ("RENTAL_IN_PROGRESS".equals(r.rejectCode()) || "FEE_PENDING".equals(r.rejectCode())))
            return rejected(Objects.requireNonNull(r.rejectCode()));
        return UNKNOWN;
    }

    private static Verdict billingResult(BillingWithdrawalClient.@Nullable Reply r) {
        if (r == null) return UNKNOWN;
        var blocks = r.blocks();
        if ("LOCKED".equals(r.result())
                && "PROCESSING".equals(r.lockStatus())
                && r.remainingPassCount() != null
                && r.remainingPassCount() >= 0
                && (blocks == null || blocks.isEmpty())) return APPROVED;
        if (!"BLOCKED".equals(r.result()) || blocks == null || blocks.isEmpty()) return UNKNOWN;
        boolean payment = false;
        for (var block : blocks) {
            if (block == null || block.count() == null || block.count() < 1 || block.reason() == null) return UNKNOWN;
            switch (block.reason()) {
                case "ARREARS", "ORDER_PENDING", "ARREARS_PAYMENT_CHECKING" -> payment = true;
                case "PASS_REFUND_CHECKING", "DIFF_REFUND_OPEN" -> {}
                default -> {
                    return UNKNOWN;
                }
            }
        }
        return rejected(payment ? "PAYMENT_ARREARS" : "REFUND_IN_PROGRESS");
    }
}
