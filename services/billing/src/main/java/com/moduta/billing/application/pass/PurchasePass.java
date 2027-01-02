package com.moduta.billing.application.pass;

import com.moduta.billing.application.copy.TenantCopyReader;
import com.moduta.billing.application.pass.dto.PurchasePassCommand;
import com.moduta.billing.application.pass.dto.PurchasePassResult;
import com.moduta.billing.application.pass.mapper.PurchaseResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.CurrentPolicy;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyCopyRepository;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.pass.BlockReason;
import com.moduta.billing.domain.pass.OrderWithPass;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-02 이용권 구매 및 발급. 주문을 결제 대기로 먼저 저장한 뒤 payment에 결제를 만들게 하고, 결제 결과는 F-BIL-18이 반영한다.
 *
 * <p>요청 고유값마다 주문은 하나다. 같은 요청이 다시 오면 처음 주문의 지금 상태를 답한다.
 */
@Service
@RequiredArgsConstructor
public class PurchasePass {

    private final MemberRepository members;
    private final PurchaseOrderRepository orders;
    private final PassRepository passes;
    private final PassHolderReader holders;
    private final PolicyCopyRepository policies;
    private final TenantCopyReader tenants;
    private final RequestOrderPayment requestOrderPayment;
    private final PurchaseResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    public PurchasePassResult execute(PurchasePassCommand command) {
        Accepted accepted = transaction.execute(status -> accept(command));
        @Nullable String orderId = accepted.orderId();
        if (orderId == null) {
            return Objects.requireNonNull(accepted.termsChanged());
        }
        LogContext.businessId(orderId);
        requestPayment(orderId);
        OrderWithPass ordered = orders.findWithPass(orderId).orElseThrow();
        return mapper.toOrdered(
                ordered.order(), new PurchaseResultMapper.Issuance(ordered.passId(), accepted.isCreated()));
    }

    /** 답을 받지 못했거나 받은 답을 저장하지 못했으면, 이번 요청이 오류로 끝나더라도 응답과 따로 다시 요청하게 한다(E3). */
    private void requestPayment(String orderId) {
        boolean isConfirmed = false;
        try {
            isConfirmed = requestOrderPayment.execute(orderId);
        } finally {
            if (!isConfirmed) {
                events.publishEvent(new RequestOrderPayment.Unconfirmed(orderId));
            }
        }
    }

    /**
     * 2단계와 3단계 앞부분. 회원 행을 잡아 구매, 환불, 탈퇴, 미납 등록과 차례를 세우고 주문을 저장한다.
     *
     * <p>같은 요청인지를 자격보다 먼저 본다. 그사이 살 수 없게 됐어도 이미 만든 주문은 끝까지 간다(A1).
     */
    private Accepted accept(PurchasePassCommand command) {
        members.insertIfAbsent(command.getUserId());
        members.findByIdForUpdate(command.getUserId());
        Optional<PurchaseOrder> first = orders.findByUserIdAndRequestKey(command.getUserId(), command.getRequestKey());
        if (first.isPresent()) {
            return new Accepted(requireSameRequest(first.get(), command), false, null);
        }
        // 무료면 이 트랜잭션에서 발급한다. 그사이 중지·종료가 적용되면 보유자 알림(F-BIL-22)이 이 이용권을 보지 못한다.
        // 무료인지는 시각을 읽어야 알 수 있어 유료도 잡는다
        Optional<TenantSnapshot> tenantCopy = tenants.findForShare(command.getTenantId());
        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        requireHolderAllowed(command, now);
        CurrentPolicy policy = policies.findCurrent(
                        command.getTenantId(), command.getProductId(), now.atOffset(ZoneOffset.UTC))
                .filter(CurrentPolicy::hasTerms)
                .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE));
        if (policy.changeSeq() != command.getConfirmedChangeSeq()) {
            return new Accepted(null, false, mapper.toTermsChanged(policy));
        }
        @Nullable PassProduct product = policy.product();
        if (product == null || !product.isOnSale()) {
            throw new BusinessException(BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE);
        }
        if (!tenants.require(command.getTenantId(), tenantCopy).isPurchaseAllowed(now)) {
            throw new BusinessException(BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE);
        }
        return new Accepted(createOrder(command, policy, now.atOffset(ZoneOffset.UTC)), true, null);
    }

    private void requireHolderAllowed(PurchasePassCommand command, Instant now) {
        List<BlockReason> reasons =
                holders.read(command.getUserId(), command.getTenantId(), now).findPurchaseBlockReasons(now);
        if (!reasons.isEmpty()) {
            throw new BusinessException(toErrorCode(reasons.getFirst()));
        }
    }

    /** 0원이면 결제 없이 그 자리에서 발급한다(A2). */
    private String createOrder(PurchasePassCommand command, CurrentPolicy policy, OffsetDateTime now) {
        PurchaseOrder order = PurchaseOrder.create(
                numbers.next(), command.getUserId(), command.getTenantId(), command.getRequestKey(), policy, now);
        orders.insert(order);
        if (!order.isPending()) {
            passes.insert(Pass.issueFree(numbers.next(), order, now));
        }
        return order.getOrderId();
    }

    private static String requireSameRequest(PurchaseOrder first, PurchasePassCommand command) {
        if (!first.hasSameRequest(command.getTenantId(), command.getProductId(), command.getConfirmedChangeSeq())) {
            throw new BusinessException(BillingErrorCode.BIL_KEY_CONFLICT);
        }
        return first.getOrderId();
    }

    private static BillingErrorCode toErrorCode(BlockReason reason) {
        return switch (reason) {
            case WITHDRAWAL_IN_PROGRESS -> BillingErrorCode.BIL_WITHDRAWAL_IN_PROGRESS;
            case ARREARS -> BillingErrorCode.BIL_ARREARS_RESTRICTED;
            case PASS_OWNED, PASS_REFUNDING -> BillingErrorCode.BIL_PASS_ALREADY_OWNED;
            case ORDER_PENDING -> BillingErrorCode.BIL_ORDER_PENDING;
            case TENANT_RESTRICTED -> BillingErrorCode.BIL_TENANT_NOT_PURCHASABLE;
            case PRODUCT_NOT_ON_SALE, PRODUCT_NOT_SYNCED -> BillingErrorCode.BIL_PRODUCT_NOT_AVAILABLE;
            case PASS_NOT_FOUND, PASS_EXPIRED -> throw new IllegalArgumentException("구매를 막는 사유가 아닙니다: " + reason);
        };
    }

    /**
     * 요청을 받아들인 결과. 주문 번호와 바뀐 조건 가운데 하나만 있다.
     *
     * @param isCreated 이번 요청으로 주문을 만들었는지
     * @param termsChanged 시민이 확인한 뒤 조건이 바뀌어 주문을 만들지 않았을 때의 답
     */
    private record Accepted(
            @Nullable String orderId,
            boolean isCreated,
            @Nullable PurchasePassResult termsChanged) {}
}
