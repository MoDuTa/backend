package com.moduta.simulator.domain.pg;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Duration;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 결제 시뮬레이터가 받은 승인 요청과 결과(R-SIM-04). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MockPayment {

    @Id
    private String paymentId;

    private int amount;

    @Enumerated(EnumType.STRING)
    private MockCard mockCard;

    @Enumerated(EnumType.STRING)
    private MockPaymentResult result;

    private boolean isResponded;
    private OffsetDateTime requestedAt;
    private OffsetDateTime visibleAt;
    private int canceledTotal;

    private MockPayment(
            String paymentId, int amount, MockCard mockCard, OffsetDateTime requestedAt, OffsetDateTime visibleAt) {
        this.paymentId = paymentId;
        this.amount = amount;
        this.mockCard = mockCard;
        this.result = mockCard.result();
        this.isResponded = mockCard.isResponded();
        this.requestedAt = requestedAt;
        this.visibleAt = visibleAt;
    }

    /**
     * 모의 카드로 결과를 정한다.
     *
     * @param lateApprovalDelay 늦은 승인 카드의 승인이 거래 조회에 보이기까지의 시간
     */
    public static MockPayment create(
            String paymentId, int amount, MockCard mockCard, OffsetDateTime requestedAt, Duration lateApprovalDelay) {
        OffsetDateTime visibleAt =
                mockCard == MockCard.LATE_APPROVE ? requestedAt.plus(lateApprovalDelay) : requestedAt;
        return new MockPayment(paymentId, amount, mockCard, requestedAt, visibleAt);
    }

    public boolean hasSameRequest(int otherAmount, MockCard otherCard) {
        return amount == otherAmount && mockCard == otherCard;
    }

    /** 늦은 승인만 시각을 본다. 나머지도 보면 DB의 시계를 맞춰 시각이 조금 뒤로 갔을 때 이미 답한 거래를 없다고 한다. */
    public boolean isVisibleAt(OffsetDateTime now) {
        return mockCard != MockCard.LATE_APPROVE || !visibleAt.isAfter(now);
    }

    /** 승인된 결제에서 이만큼을 더 취소하면 승인액을 넘는지. 더한 값은 정수 범위를 넘을 수 있어 뺀 값과 비교한다. */
    public boolean isOverAmount(int cancelAmount) {
        return result == MockPaymentResult.APPROVED && cancelAmount > amount - canceledTotal;
    }
}
