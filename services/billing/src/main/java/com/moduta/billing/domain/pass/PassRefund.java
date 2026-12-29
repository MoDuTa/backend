package com.moduta.billing.domain.pass;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 이용권 환불 신청 한 번과 그 결과(ERD 3.6). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PassRefund {

    @Id
    private String refundAttemptId;

    private String passId;
    private String userId;

    /** 확정 요청액(원) */
    private int amount;

    @Enumerated(EnumType.STRING)
    private RefundRule refundRule;

    @Enumerated(EnumType.STRING)
    private PassRefundStatus status;

    /** 카드 취소액(원). 환불이 끝나야 있다. */
    private @Nullable Integer cardCancelAmount;

    private @Nullable Integer mileageRestoreAmount;
}
