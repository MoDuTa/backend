package com.moduta.payment.domain.payment;

import com.moduta.payment.domain.check.CheckInterval;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** billing의 원 업무 하나에 대한 결제 한 건. 상태는 행을 잠근 다음에 바꾼다(ERD 3.1). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment {

    /** 결제 화면 유효시간(기능명세서 0.5) */
    private static final Duration SCREEN_VALIDITY = Duration.ofMinutes(3);

    /** 유효 시각 직전에 받은 승인 요청이 mileage의 답을 기다리는 동안 만료로 끝내지 않는 시간(D-PAY-25) */
    public static final Duration EXPIRY_GRACE = Duration.ofSeconds(10);

    /** 거래 없음으로 끝낸 결제를 한 번 더 조회하기까지의 시간 */
    public static final Duration LATE_CHECK_DELAY = Duration.ofMinutes(10);

    @Id
    private String paymentId;

    @Enumerated(EnumType.STRING)
    private SourceType sourceType;

    private String sourceId;
    private String tenantId;
    private String userId;
    private int amount;

    /** 가장 최근 승인 요청의 마일리지 사용액. 보류하지 못했어도 남아 있고 다음 요청이 덮어쓴다. */
    private int mileageAmount;

    private int cardAmount;

    /** 요청 차수. 승인 요청을 받을 때마다 1씩 올린다. */
    private long requestSeq;

    /** mileage에 보류를 마지막으로 요청한 차수. 요청한 적이 없으면 null */
    private @Nullable Long lastHoldSeq;

    @Enumerated(EnumType.STRING)
    private @Nullable MockCard mockCard;

    @Enumerated(EnumType.STRING)
    private PaymentStatus status;

    @Enumerated(EnumType.STRING)
    private @Nullable FailReason failReason;

    private OffsetDateTime expiresAt;
    private @Nullable OffsetDateTime approvalRequestedAt;
    private @Nullable OffsetDateTime closedAt;

    /** F-PAY-07이 거래를 조회할 시각. 승인 중일 때만 있다. */
    private @Nullable OffsetDateTime nextCheckAt;

    /** 거래 없음으로 끝낸 결제에 늦은 승인이 있는지 조회할 시각. 조회를 마치면 null */
    private @Nullable OffsetDateTime lateCheckAt;

    /** 거래를 조회한 횟수. 거래 없음으로 끝낸 뒤의 재조회도 이어서 센다. */
    private int checkCount;

    private Payment(
            String paymentId,
            SourceType sourceType,
            String sourceId,
            String tenantId,
            String userId,
            int amount,
            OffsetDateTime expiresAt) {
        this.paymentId = paymentId;
        this.sourceType = sourceType;
        this.sourceId = sourceId;
        this.tenantId = tenantId;
        this.userId = userId;
        this.amount = amount;
        this.cardAmount = amount;
        this.status = PaymentStatus.PENDING;
        this.expiresAt = expiresAt;
    }

    /**
     * 결제 대기로 만든다.
     *
     * @param amount 항목 금액의 합
     */
    public static Payment create(
            String paymentId,
            SourceType sourceType,
            String sourceId,
            String tenantId,
            String userId,
            int amount,
            OffsetDateTime now) {
        return new Payment(paymentId, sourceType, sourceId, tenantId, userId, amount, now.plus(SCREEN_VALIDITY));
    }

    public boolean isPending() {
        return status == PaymentStatus.PENDING;
    }

    public boolean isApproving() {
        return status == PaymentStatus.APPROVING;
    }

    public boolean isClosed() {
        return status.isClosed();
    }

    /**
     * 거래 조회에 거래가 없다는 답을 믿고 실패로 끝내도 되는지(R-PAY-03). 승인을 요청한 직후에는 거래가 아직 보이지 않을 수 있다.
     *
     * @param checkedAt 거래를 조회하기 시작한 시각
     */
    public boolean isNoTransactionSettledAt(OffsetDateTime checkedAt) {
        return approvalRequestedAt != null && !checkedAt.isBefore(approvalRequestedAt.plus(CheckInterval.SETTLED));
    }

    /** 거래를 조회해도 결과를 모르기 시작한 시각. 거래 없음으로 끝낸 결제는 다시 조회하기로 한 때부터 센다(D-PAY-13). */
    public OffsetDateTime unresolvedSince() {
        return isApproving()
                ? Objects.requireNonNull(approvalRequestedAt)
                : Objects.requireNonNull(closedAt).plus(LATE_CHECK_DELAY);
    }

    /** 유효 시각이 되면 승인 요청을 받지 않는다. */
    public boolean isExpiredAt(OffsetDateTime now) {
        return !now.isBefore(expiresAt);
    }

    /** 이 차수의 승인 요청을 이어서 처리해도 되는지. 그사이 끝났거나 나중 요청이 왔으면 아니다. */
    public boolean isPendingFor(long seq) {
        return isPending() && requestSeq == seq;
    }

    /** 마일리지 마지막 차수(D-PAY-18). 보류를 요청한 적이 있는 결제가 끝났을 때만 있고, 마지막 요청의 사용액이 0P여도 그 차수다. */
    public @Nullable Long getMileageLastSeq() {
        return isClosed() && lastHoldSeq != null ? requestSeq : null;
    }

    /**
     * 승인 요청을 받는다(F-PAY-01 2단계).
     *
     * @param usedMileage 마일리지 사용액. 결제 금액 이하
     * @param card 카드 결제액이 있을 때만 쓴다
     */
    public void acceptApprovalRequest(int usedMileage, @Nullable MockCard card) {
        require(PaymentStatus.PENDING);
        requestSeq++;
        mileageAmount = usedMileage;
        cardAmount = amount - usedMileage;
        mockCard = cardAmount > 0 ? card : null;
        if (usedMileage > 0) {
            lastHoldSeq = requestSeq;
        }
    }

    /** 카드 승인을 보내기 직전에 승인 중으로 바꾼다. 이 뒤로는 결제 대기로 돌아가지 않는다. */
    public void startApproving(OffsetDateTime now) {
        require(PaymentStatus.PENDING);
        status = PaymentStatus.APPROVING;
        approvalRequestedAt = now;
        nextCheckAt = now.plus(CheckInterval.SETTLED);
    }

    /** 카드 결제액이 없으면 결제 대기에서, 있으면 승인 중에서 성공으로 끝낸다. */
    public void succeed(OffsetDateTime now) {
        require(cardAmount == 0 ? PaymentStatus.PENDING : PaymentStatus.APPROVING);
        close(PaymentStatus.SUCCEEDED, now);
    }

    public void fail(FailReason reason, OffsetDateTime now) {
        require(PaymentStatus.APPROVING);
        failReason = reason;
        close(PaymentStatus.FAILED, now);
    }

    /** 시민이 승인을 요청하기 전에 화면에서 취소한다. */
    public void cancel(OffsetDateTime now) {
        require(PaymentStatus.PENDING);
        close(PaymentStatus.CANCELED, now);
    }

    private void close(PaymentStatus result, OffsetDateTime now) {
        status = result;
        closedAt = now;
        nextCheckAt = null;
    }

    private void require(PaymentStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("결제가 %s가 아니라 %s입니다: %s".formatted(expected, status, paymentId));
        }
    }
}
