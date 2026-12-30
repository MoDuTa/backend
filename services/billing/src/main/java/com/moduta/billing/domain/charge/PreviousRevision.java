package com.moduta.billing.domain.charge;

import java.util.Optional;
import java.util.Set;

/** 정정과 비교할 앞 차수(F-BIL-12 1단계). 반영한 차수이거나, 결제가 끝나면 반영될 보관한 정정이다. */
public record PreviousRevision(long revision, String tenantId, int amount, String endReason) {

    /** 앞 차수가 이 사유로 끝났을 때만 요금을 정정할 수 있다(D-BIL-17). */
    private static final Set<String> CORRECTABLE_END_REASONS =
            Set.of("THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_RETURN");

    public static PreviousRevision of(RentalCharge charge) {
        return new PreviousRevision(
                charge.getAppliedRevision(), charge.getTenantId(), charge.getAmount(), charge.getEndReason());
    }

    public static PreviousRevision of(ChargeRevision held) {
        return new PreviousRevision(held.getRevision(), held.getTenantId(), held.getAmount(), held.getEndReason());
    }

    /** 이 차수 다음에 반영할 수 없는 정정이면 그 사유(F-BIL-12 E2). 금액은 같거나 줄어들어야 한다. */
    public Optional<ChargeRejectReason> findRejectReason(ChargeRevisionContent correction) {
        if (!tenantId.equals(correction.tenantId())) {
            return Optional.of(ChargeRejectReason.TENANT_MISMATCH);
        }
        if (!CORRECTABLE_END_REASONS.contains(endReason)) {
            return Optional.of(ChargeRejectReason.NOT_THEFT_CHARGE);
        }
        return correction.amount() > amount ? Optional.of(ChargeRejectReason.AMOUNT_INCREASED) : Optional.empty();
    }
}
