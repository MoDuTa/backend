package com.moduta.billing.domain.arrears;

import com.moduta.billing.domain.charge.RentalCharge;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 대여 하나의 미납. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Arrears {
    @Id
    private String arrearsId;

    private String rentalId;
    private String userId;
    private String tenantId;

    /** 첫 확정의 종료 사유 코드 */
    private String reason;

    /** 미납을 등록한 시각 */
    private OffsetDateTime occurredAt;

    private int initialAmount;

    /** 정정까지 반영한 현재 확정액(원) */
    private int amount;

    /** 납부할 때의 금액(원). 납부 완료만 있다 */
    private @Nullable Integer paidAmount;

    /** 납부한 결제와 그 항목. 차액을 돌려줄 때 쓴다. 납부 완료만 있다 */
    private @Nullable String paymentId;

    private @Nullable String paymentItemId;

    @Enumerated(EnumType.STRING)
    private ArrearsStatus status;

    /** 이 미납을 담고 결제를 확인 중인 요청. 둘 이상의 결제에 함께 들어가지 않게 한다 */
    private @Nullable String activeRequestId;

    /** 차액 환불로 요청한 금액의 합(원) */
    private int refundRequestedTotal;

    private int refundedTotal;

    /** 0원보다 크게 확정된 대여의 미납을 만든다. */
    public static Arrears create(String arrearsId, RentalCharge charge, OffsetDateTime occurredAt) {
        Arrears arrears = new Arrears();
        arrears.arrearsId = arrearsId;
        arrears.rentalId = charge.getRentalId();
        arrears.userId = charge.getUserId();
        arrears.tenantId = charge.getTenantId();
        arrears.reason = charge.getEndReason();
        arrears.occurredAt = occurredAt;
        arrears.initialAmount = charge.getAmount();
        arrears.amount = charge.getAmount();
        arrears.status = ArrearsStatus.UNPAID;
        return arrears;
    }

    public boolean isPaid() {
        return status == ArrearsStatus.PAID;
    }

    /** 결제를 확인 중이라 금액을 바꿀 수 없는지(F-BIL-12 E1) */
    public boolean isPaymentInProgress() {
        return activeRequestId != null;
    }

    /** 더 돌려줘도 합계가 처음 낸 금액을 넘지 않는지(F-BIL-12 E3) */
    public boolean canRefund(int refundAmount) {
        return paidAmount != null && refundRequestedTotal + refundAmount <= paidAmount;
    }
}
