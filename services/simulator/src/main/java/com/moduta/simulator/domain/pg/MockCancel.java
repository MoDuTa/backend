package com.moduta.simulator.domain.pg;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 결제 시뮬레이터가 받은 취소 요청과 결과(R-SIM-04). 거절한 취소도 남긴다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MockCancel {

    @Id
    private String refundId;

    private String paymentId;
    private int cancelAmount;

    @Enumerated(EnumType.STRING)
    private MockCancelResult result;

    @Enumerated(EnumType.STRING)
    private @Nullable CancelDeclineReason declineReason;

    private boolean isResponded;
    private OffsetDateTime processedAt;

    private MockCancel(
            String refundId,
            String paymentId,
            int cancelAmount,
            @Nullable CancelDeclineReason declineReason,
            boolean isResponded,
            OffsetDateTime processedAt) {
        this.refundId = refundId;
        this.paymentId = paymentId;
        this.cancelAmount = cancelAmount;
        this.result = declineReason == null ? MockCancelResult.CANCELED : MockCancelResult.CANCEL_DECLINED;
        this.declineReason = declineReason;
        this.isResponded = isResponded;
        this.processedAt = processedAt;
    }

    /**
     * 처리한 취소를 만든다.
     *
     * @param declineReason 거절한 이유. 취소됐으면 null
     * @param isResponded 이 요청에 답하는지. 취소 응답 없음 재현이면 false
     */
    public static MockCancel create(
            String refundId,
            String paymentId,
            int cancelAmount,
            @Nullable CancelDeclineReason declineReason,
            boolean isResponded,
            OffsetDateTime processedAt) {
        return new MockCancel(refundId, paymentId, cancelAmount, declineReason, isResponded, processedAt);
    }

    public boolean hasSameRequest(String otherPaymentId, int otherAmount) {
        return paymentId.equals(otherPaymentId) && cancelAmount == otherAmount;
    }
}
