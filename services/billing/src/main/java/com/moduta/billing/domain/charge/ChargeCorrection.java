package com.moduta.billing.domain.charge;

import com.moduta.billing.domain.arrears.Arrears;

/**
 * 미납의 금액을 줄인 정정 하나(ERD 3.14).
 *
 * @param refundAmount 돌려줄 차액(원). 납부하기 전의 정정이면 0
 */
public record ChargeCorrection(
        String rentalId,
        long revision,
        String arrearsId,
        String userId,
        String tenantId,
        int beforeAmount,
        int afterAmount,
        int refundAmount) {

    /** 납부한 미납이면 줄어든 만큼을 모두 돌려준다. */
    public static ChargeCorrection create(Arrears arrears, ChargeRevisionContent correction) {
        return new ChargeCorrection(
                correction.rentalId(),
                correction.revision(),
                arrears.getArrearsId(),
                arrears.getUserId(),
                arrears.getTenantId(),
                arrears.getAmount(),
                correction.amount(),
                arrears.isPaid() ? arrears.getAmount() - correction.amount() : 0);
    }

    public boolean hasRefund() {
        return refundAmount > 0;
    }
}
