package com.moduta.payment.domain.abnormalcancel;

import com.moduta.payment.domain.payment.Payment;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 실패로 끝낸 결제에 뒤늦게 확인된 승인의 전액 취소. 환불이 아니며 원 결제의 상태를 바꾸지 않는다(D-PAY-04). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AbnormalCancel {

    @Id
    private String paymentId;

    /** 결제 시뮬레이터 취소의 멱등 키 */
    private String cancelId;

    private String tenantId;
    private int amount;
    private OffsetDateTime detectedAt;

    /** 취소를 마지막으로 요청한 시각. 아직 요청하지 않았으면 null */
    private @Nullable OffsetDateTime cancelRequestedAt;

    @Enumerated(EnumType.STRING)
    private AbnormalCancelResult result;

    private int checkCount;

    /** 결과를 모를 때만 있다. */
    private @Nullable OffsetDateTime nextCheckAt;

    private AbnormalCancel(Payment payment, String cancelId, OffsetDateTime detectedAt) {
        this.paymentId = payment.getPaymentId();
        this.cancelId = cancelId;
        this.tenantId = payment.getTenantId();
        this.amount = payment.getCardAmount();
        this.detectedAt = detectedAt;
        this.result = AbnormalCancelResult.PENDING;
        this.nextCheckAt = detectedAt;
    }

    /** 늦은 승인을 발견한 때 만든다. 취소는 다음 취소 확인 회차에 바로 요청한다. */
    public static AbnormalCancel detect(Payment payment, String cancelId, OffsetDateTime detectedAt) {
        return new AbnormalCancel(payment, cancelId, detectedAt);
    }
}
