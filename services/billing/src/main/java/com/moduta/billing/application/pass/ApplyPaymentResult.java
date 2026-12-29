package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.PaymentOutcome;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.OpsAlert;
import com.moduta.billing.application.port.AlertPort.OpsAlertType;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.notice.ClosureNoticeSentRepository;
import com.moduta.billing.domain.opscase.OpsCaseRepository;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.billing.domain.pass.Pass;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PurchaseOrder;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import com.moduta.billing.domain.pass.PurchaseOrderStatus;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-18 결제 종료와 청구 반영(이용권 구매). 결제에 성공한 주문을 완료하고 이용권을 한 장 발급하거나, 성공하지 못한 주문을 취소한다.
 *
 * <p>EV-PAY-01과 결제 생성의 응답이 같은 결과를 함께 알려 줄 수 있다. 주문을 결제 대기에서 바꾼 쪽만 발급하므로 여러 번 불러도 한 장이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyPaymentResult {

    private static final String PASS_ITEM = "PASS";
    private static final String PASS_PURCHASE = "PASS_PURCHASE";

    private final MemberRepository members;
    private final PurchaseOrderRepository orders;
    private final PassRepository passes;
    private final TenantSnapshotRepository snapshots;
    private final ClosureNoticeSentRepository closureNotices;
    private final OpsCaseRepository opsCases;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final DatabaseTime databaseTime;

    /** 저장한 주문과 맞지 않는 결과는 반영하지 않고 사람이 확인할 건으로 남긴다. 거절하지 않으므로 받은 이벤트는 처리한 것이 된다. */
    @Transactional
    public void execute(ApplyPaymentResultCommand result) {
        LogContext.businessId(result.getOrderId());
        Optional<String> userId = orders.findUserId(result.getOrderId());
        if (userId.isEmpty()) {
            // 주문은 결제를 요청하기 전에 저장하므로 정상이면 오지 않는다
            openCase(OpsCaseType.RESULT_MISMATCH, result, null);
            return;
        }
        // 구매, 환불, 탈퇴와 차례를 세운다. 주문을 만들 때 회원 행이 생겼다
        members.findByIdForUpdate(userId.get());
        PurchaseOrder order = orders.findByIdForUpdate(result.getOrderId()).orElseThrow();
        ApplyPaymentResultCommand.@Nullable Item item = findPaidItem(order, result);
        if (item == null) {
            openCase(OpsCaseType.RESULT_MISMATCH, result, order);
        } else if (!order.isPending()) {
            reviewClosed(order, result);
        } else if (result.getOutcome() == PaymentOutcome.SUCCEEDED) {
            complete(order, result, item);
        } else {
            cancel(order, result);
        }
    }

    /** 결제 번호·회원·지자체·항목·금액이 모두 맞으면 그 항목, 하나라도 다르면 null */
    private static ApplyPaymentResultCommand.@Nullable Item findPaidItem(
            PurchaseOrder order, ApplyPaymentResultCommand result) {
        if (!order.canBePaidBy(result.getPaymentId())
                || !order.getUserId().equals(result.getUserId())
                || !order.getTenantId().equals(result.getTenantId())
                || result.getItems().size() != 1) {
            return null;
        }
        ApplyPaymentResultCommand.Item item = result.getItems().getFirst();
        return item.itemType().equals(PASS_ITEM)
                        && item.sourceItemId().equals(order.getOrderId())
                        && item.amount() == order.getPrice()
                ? item
                : null;
    }

    /** 1단계. 주문에 저장한 조건으로 이용권을 한 장 발급한다. */
    private void complete(PurchaseOrder order, ApplyPaymentResultCommand result, ApplyPaymentResultCommand.Item item) {
        OffsetDateTime now = now();
        if (orders.completeIfPending(order.getOrderId(), result.getPaymentId(), result.getClosedAt(), now) == 0) {
            return;
        }
        Pass pass = Pass.issuePaid(
                numbers.next(), order, result.getPaymentId(), item.paymentItemId(), result.getClosedAt(), now);
        passes.insert(pass);
        if (order.isDelayGuided()) {
            alertPayment(
                    UserAlertType.BIL_PAYMENT_SUCCEEDED,
                    order,
                    result,
                    now,
                    Map.of("sourceType", PASS_PURCHASE, "passId", pass.getPassId()));
        }
        alertStoppedTenant(pass, now);
    }

    /** 3단계. 시민이 직접 취소했거나 결제 화면이 만료된 것은 알리지 않는다(5단계). */
    private void cancel(PurchaseOrder order, ApplyPaymentResultCommand result) {
        OffsetDateTime now = now();
        if (orders.cancelIfPending(order.getOrderId(), result.getPaymentId(), now) == 0) {
            return;
        }
        if (order.isDelayGuided() && result.getOutcome() == PaymentOutcome.FAILED) {
            alertPayment(UserAlertType.BIL_PAYMENT_FAILED, order, result, now, Map.of("sourceType", PASS_PURCHASE));
        }
    }

    /** E1. 이미 끝난 주문에 같은 결과가 다시 온 것이면 할 일이 없다. */
    private void reviewClosed(PurchaseOrder order, ApplyPaymentResultCommand result) {
        boolean isPaid = result.getOutcome() == PaymentOutcome.SUCCEEDED;
        boolean isCompleted = order.getStatus() == PurchaseOrderStatus.COMPLETED;
        if (isPaid == isCompleted) {
            return;
        }
        openCase(isPaid ? OpsCaseType.LATE_SUCCESS : OpsCaseType.RESULT_MISMATCH, result, order);
    }

    /**
     * 운영 중지·종료가 이미 적용된 지자체의 이용권을 받은 회원에게 알린다. F-BIL-22의 알림과 합쳐 한 번이다(D-BIL-20).
     *
     * <p>발급을 커밋할 때까지 중지·종료가 적용되지 못하게 잡는다. 그사이 적용되면 보유자를 찾는 F-BIL-22에도 이 이용권이 보이지 않아 안내가 빠진다.
     */
    private void alertStoppedTenant(Pass pass, OffsetDateTime now) {
        @Nullable
        TenantSnapshot tenant = snapshots.findForShare(pass.getTenantId()).orElse(null);
        @Nullable AppliedTenantStatus<Boolean> stopped = tenant == null ? null : tenant.findStopped();
        if (tenant == null
                || stopped == null
                || closureNotices.insertIssuedIfAbsent(pass.getTenantId(), stopped.appliedNo(), pass.getUserId())
                        == 0) {
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenantName", tenant.name());
        params.put("passId", pass.getPassId());
        alerts.requestUserAlert(new UserAlert(
                stopped.status() == TenantStatus.PAUSED
                        ? UserAlertType.BIL_TENANT_PAUSED
                        : UserAlertType.BIL_TENANT_ENDED,
                pass.getUserId(),
                pass.getTenantId(),
                "%s:%d:%s".formatted(pass.getTenantId(), stopped.appliedNo(), pass.getUserId()),
                pass.getPassId(),
                now,
                params));
    }

    private void alertPayment(
            UserAlertType type,
            PurchaseOrder order,
            ApplyPaymentResultCommand result,
            OffsetDateTime now,
            Map<String, String> params) {
        alerts.requestUserAlert(new UserAlert(
                type,
                order.getUserId(),
                order.getTenantId(),
                result.getPaymentId(),
                result.getPaymentId(),
                now,
                params));
    }

    private void openCase(OpsCaseType type, ApplyPaymentResultCommand result, @Nullable PurchaseOrder order) {
        OffsetDateTime now = now();
        String caseId = numbers.next();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("received", describe(result));
        detail.put("saved", order == null ? null : describe(order));
        int inserted = opsCases.insertOrderCaseIfAbsent(
                caseId,
                type,
                result.getOrderId(),
                order == null ? result.getTenantId() : order.getTenantId(),
                order == null ? result.getUserId() : order.getUserId(),
                detail,
                now);
        if (inserted == 0) {
            return;
        }
        log.error("결제 결과가 저장한 주문과 맞지 않아 반영하지 않았습니다. 종류 {}, 결제 {}", type, result.getPaymentId());
        alerts.requestOpsAlert(new OpsAlert(
                OpsAlertType.BIL_PAYMENT_RESULT_MISMATCH,
                order == null ? result.getTenantId() : order.getTenantId(),
                caseId,
                result.getOrderId(),
                now,
                Map.of("caseType", type.name(), "targetType", "ORDER")));
    }

    private static Map<String, Object> describe(ApplyPaymentResultCommand result) {
        Map<String, Object> received = new LinkedHashMap<>();
        received.put("paymentId", result.getPaymentId());
        received.put("status", result.getOutcome().name());
        received.put("closedAt", result.getClosedAt().toString());
        received.put("userId", result.getUserId());
        received.put("tenantId", result.getTenantId());
        received.put("items", describeItems(result.getItems()));
        return received;
    }

    private static List<Map<String, Object>> describeItems(List<ApplyPaymentResultCommand.Item> items) {
        return items.stream()
                .map(item -> Map.<String, Object>of(
                        "paymentItemId", item.paymentItemId(),
                        "itemType", item.itemType(),
                        "sourceItemId", item.sourceItemId(),
                        "amount", item.amount()))
                .toList();
    }

    private static Map<String, Object> describe(PurchaseOrder order) {
        Map<String, Object> saved = new LinkedHashMap<>();
        saved.put("paymentId", order.getPaymentId());
        saved.put("status", order.getStatus().name());
        saved.put("userId", order.getUserId());
        saved.put("tenantId", order.getTenantId());
        saved.put("price", order.getPrice());
        return saved;
    }

    /** 잠금을 기다린 뒤의 시각 */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
