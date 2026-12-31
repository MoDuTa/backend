package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.copy.CurrentPolicy;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.OffsetDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 이용권 구매 요청 한 건과 결제 결과. 주문할 때의 상품 조건과 환불 기준을 그대로 가진다(R-BIL-04). */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PurchaseOrder {

    @Id
    private String orderId;

    private String userId;
    private String tenantId;

    /** 시민이 보낸 요청 고유값 */
    private String requestKey;

    private String productId;
    private String productName;
    private String policyVersion;

    /** 시민이 확인하고 보낸 변경 순서. 같은 요청인지 비교할 때 쓴다. */
    private long confirmedChangeSeq;

    private int price;
    private int rideMinutes;
    private int validDays;
    private int refundWindowDays;

    @Enumerated(EnumType.STRING)
    private PartialRefund partialRefund;

    @Enumerated(EnumType.STRING)
    private PurchaseOrderStatus status;

    /** 무료 이용권과 결제 생성의 답을 받지 못한 주문은 null */
    private @Nullable String paymentId;

    /** 시민에게 확인 중으로 안내했는지. 최종 결과를 알림으로 보낼지 정한다(D-BIL-47). */
    private boolean isDelayGuided;

    private OffsetDateTime requestedAt;
    private @Nullable OffsetDateTime closedAt;

    @Enumerated(EnumType.STRING)
    private @Nullable OrderCancelReason cancelReason;

    /** 결과를 payment에 다시 확인한 횟수. 결제 번호를 받으면 0부터 다시 센다. */
    private int checkCount;

    /** F-BIL-21이 payment에 다시 확인할 시각. 결제 대기일 때만 있다. */
    private @Nullable OffsetDateTime nextCheckAt;

    /** 확인이 오래 걸린다고 ROOT에 알린 시각. 한 번만 알린다 */
    private @Nullable OffsetDateTime opsAlertedAt;

    /**
     * 지금 시행 중인 조건으로 주문을 만든다. 0원이면 결제할 것이 없어 바로 완료다(D-BIL-03).
     *
     * <p>결제 번호를 받기 전에 서버가 멈춰도 다음 확인에서 바로 잇도록 확인 시각은 요청 시각으로 둔다.
     */
    public static PurchaseOrder create(
            String orderId,
            String userId,
            String tenantId,
            String requestKey,
            CurrentPolicy policy,
            OffsetDateTime now) {
        PassProduct product = Objects.requireNonNull(policy.product());
        PurchaseOrder order = new PurchaseOrder();
        order.orderId = orderId;
        order.userId = userId;
        order.tenantId = tenantId;
        order.requestKey = requestKey;
        order.productId = product.productId();
        order.productName = product.productName();
        order.policyVersion = policy.policyVersion();
        order.confirmedChangeSeq = policy.changeSeq();
        order.price = product.price();
        order.rideMinutes = product.rideMinutes();
        order.validDays = product.validDays();
        order.refundWindowDays = Objects.requireNonNull(policy.refundWindowDays());
        order.partialRefund = Objects.requireNonNull(policy.partialRefund());
        order.requestedAt = now;
        boolean isFree = product.price() == 0;
        order.status = isFree ? PurchaseOrderStatus.COMPLETED : PurchaseOrderStatus.PENDING;
        order.closedAt = isFree ? now : null;
        order.nextCheckAt = isFree ? null : now;
        return order;
    }

    public boolean hasSameRequest(String otherTenantId, String otherProductId, long otherChangeSeq) {
        return tenantId.equals(otherTenantId)
                && productId.equals(otherProductId)
                && confirmedChangeSeq == otherChangeSeq;
    }

    public boolean isPending() {
        return status == PurchaseOrderStatus.PENDING;
    }

    /** 결제 번호를 아직 받지 못했는지. 같은 주문 번호로 결제 생성을 다시 요청할 수 있다. */
    public boolean isAwaitingPaymentId() {
        return isPending() && paymentId == null;
    }

    /** 결제 번호를 아직 모르면 처음 온 번호를 이 주문의 결제로 본다. */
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
