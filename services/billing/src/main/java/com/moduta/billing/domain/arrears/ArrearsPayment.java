package com.moduta.billing.domain.arrears;

import com.moduta.billing.domain.CheckPlan;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 한 지자체의 미납을 묶어 납부하는 시도 한 번. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArrearsPayment {
    @Id
    private String requestId;

    private String userId;
    private String tenantId;

    /** 시민이 보낸 요청 고유값 */
    private String requestKey;

    private int totalAmount;

    @Enumerated(EnumType.STRING)
    private ArrearsPaymentStatus status;

    /** 결제 생성의 답을 받지 못했으면 null */
    private @Nullable String paymentId;

    /** 시민에게 확인 중으로 안내했는지. 최종 결과를 알림으로 보낼지 정한다(D-BIL-47). */
    private boolean isDelayGuided;

    private OffsetDateTime requestedAt;

    @Enumerated(EnumType.STRING)
    private @Nullable ArrearsPaymentEndReason endReason;

    /** 결과를 payment에 다시 확인한 횟수. 결제 번호를 받으면 0부터 다시 센다. */
    private int checkCount;

    /** F-BIL-21이 payment에 다시 확인할 시각. 확인 중일 때만 있다. */
    private @Nullable OffsetDateTime nextCheckAt;

    /** 확인이 오래 걸린다고 ROOT에 알린 시각. 한 번만 알린다 */
    private @Nullable OffsetDateTime opsAlertedAt;

    /** 결제 번호를 받기 전에 서버가 멈춰도 다음 확인에서 바로 잇도록 확인 시각은 요청 시각으로 둔다. */
    public static ArrearsPayment create(
            String requestId,
            String userId,
            String tenantId,
            String requestKey,
            List<Arrears> targets,
            OffsetDateTime now) {
        ArrearsPayment payment = new ArrearsPayment();
        payment.requestId = requestId;
        payment.userId = userId;
        payment.tenantId = tenantId;
        payment.requestKey = requestKey;
        payment.totalAmount = targets.stream().mapToInt(Arrears::getAmount).reduce(0, Math::addExact);
        payment.status = ArrearsPaymentStatus.CHECKING;
        payment.requestedAt = now;
        payment.nextCheckAt = now;
        return payment;
    }

    public boolean isChecking() {
        return status == ArrearsPaymentStatus.CHECKING;
    }

    /** 결제 번호를 아직 받지 못했는지. 같은 요청 번호로 결제 생성을 다시 요청할 수 있다. */
    public boolean isAwaitingPaymentId() {
        return isChecking() && paymentId == null;
    }

    /** 결제 번호를 아직 모르면 처음 온 번호를 이 요청의 결제로 본다. */
    public boolean canBePaidBy(String otherPaymentId) {
        return paymentId == null || paymentId.equals(otherPaymentId);
    }

    /** 지금 확인하면 그 뒤를 어떻게 할지. 결제 번호를 받을 때까지는 간격을 늘리지 않는다(D-BIL-24). */
    public CheckPlan planCheck(OffsetDateTime checkedAt) {
        return paymentId == null
                ? CheckPlan.everyRound(checkCount + 1, requestedAt, checkedAt)
                : CheckPlan.widening(checkCount + 1, requestedAt, checkedAt);
    }

    /** 알릴 때가 됐는데 아직 ROOT에 알리지 않았는지(F-BIL-21 E2) */
    public boolean isAlertDue(OffsetDateTime checkedAt) {
        return opsAlertedAt == null && planCheck(checkedAt).needsAlert();
    }
}
