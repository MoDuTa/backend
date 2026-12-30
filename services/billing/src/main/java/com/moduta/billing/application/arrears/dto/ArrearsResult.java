package com.moduta.billing.application.arrears.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 미납 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ArrearsResult {
    private final String arrearsId;
    private final String rentalId;
    private final String tenantId;
    private final String reason;
    private final OffsetDateTime occurredAt;
    private final int amount;
    private final String status;

    /** 이 미납을 담고 결제를 확인 중인 요청. 없으면 null */
    private final @Nullable String activeArrearsPaymentId;

    /** 납부 완료만 있다 */
    private final @Nullable Integer paidAmount;

    private final int refundRequestedTotal;
    private final int refundedTotal;
}
