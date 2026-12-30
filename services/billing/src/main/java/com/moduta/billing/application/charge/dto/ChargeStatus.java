package com.moduta.billing.application.charge.dto;

import com.moduta.billing.domain.arrears.ArrearsStatus;
import org.jspecify.annotations.Nullable;

/** 화면에 보이는 대여의 청구 상태 */
public enum ChargeStatus {
    /** 0원으로 확정돼 추가 요금이 없음 */
    NO_CHARGE,
    UNPAID,
    PAID,
    CANCELED;

    /**
     * 미납의 상태로 정한다.
     *
     * @param arrears 미납이 만들어지지 않았으면 null
     */
    public static ChargeStatus of(@Nullable ArrearsStatus arrears) {
        return arrears == null ? NO_CHARGE : valueOf(arrears.name());
    }
}
