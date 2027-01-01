package com.moduta.billing.application.arrears;

import com.moduta.billing.application.charge.ApplyHeldCorrections;
import com.moduta.billing.application.opscase.PaymentCaseRecorder;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.pass.dto.PaymentOutcome;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentItem;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.arrears.ArrearsPaymentStatus;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.arrears.ArrearsRepositoryCustom.Payment;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.opscase.OpsCaseType;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-BIL-18 결제 종료와 청구 반영(미납 납부). 결제에 성공한 요청에 담긴 미납만 납부 완료로 바꾸거나, 성공하지 못한 요청을 끝낸다.
 *
 * <p>결제하는 동안 보관한 요금 정정은 같은 트랜잭션에서 이어서 반영한다(4단계).
 *
 * <p>요청을 확인 중에서 바꾼 쪽만 미납을 바꾸므로 같은 결과가 여러 번 와도 한 번 반영한다. 남은 미납이 없으면 대여 제한이 풀린다(R-BIL-01).
 */
@Service
@RequiredArgsConstructor
public class ApplyArrearsPaymentResult {

    private static final String ARREARS_ITEM = "ARREARS";
    private static final String ARREARS_PAYMENT = "ARREARS_PAYMENT";

    private final MemberRepository members;
    private final ArrearsRepository arrears;
    private final ArrearsPaymentRepository payments;
    private final ApplyHeldCorrections applyHeldCorrections;
    private final PaymentCaseRecorder cases;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;

    /** 저장한 요청과 맞지 않는 결과는 반영하지 않고 사람이 확인할 건으로 남긴다. 거절하지 않으므로 받은 이벤트는 처리한 것이 된다. */
    @Transactional
    public void execute(ApplyPaymentResultCommand result) {
        LogContext.businessId(result.getSourceId());
        Optional<String> userId = payments.findUserId(result.getSourceId());
        if (userId.isEmpty()) {
            // 요청은 결제를 만들기 전에 저장하므로 정상이면 오지 않는다
            cases.record(OpsCaseType.RESULT_MISMATCH, OpsCaseTarget.ARREARS_PAYMENT, result, null, now());
            return;
        }
        // 납부, 미납 등록, 탈퇴와 차례를 세운다
        members.findByIdForUpdate(userId.get());
        ArrearsPayment payment =
                payments.findByIdForUpdate(result.getSourceId()).orElseThrow();
        List<ArrearsPaymentItem> items = payments.findItems(payment.getRequestId());
        if (!isRequested(payment, items, result)) {
            openCase(OpsCaseType.RESULT_MISMATCH, result, payment, items);
        } else if (!payment.isChecking()) {
            reviewClosed(payment, items, result);
        } else if (result.getOutcome() == PaymentOutcome.SUCCEEDED) {
            pay(payment, result);
        } else {
            end(payment, result);
        }
    }

    /** 결제 번호·회원·지자체와 항목마다의 미납 번호·금액이 모두 맞는지. 항목의 순서는 보지 않는다. */
    private static boolean isRequested(
            ArrearsPayment payment, List<ArrearsPaymentItem> items, ApplyPaymentResultCommand result) {
        Set<RequestedItem> requested = items.stream()
                .map(item -> new RequestedItem(ARREARS_ITEM, item.getArrearsId(), item.getAmount()))
                .collect(Collectors.toSet());
        return payment.canBePaidBy(result.getPaymentId())
                && payment.getUserId().equals(result.getUserId())
                && payment.getTenantId().equals(result.getTenantId())
                && result.getItems().size() == items.size()
                && result.getItems().stream()
                        .map(item -> new RequestedItem(item.itemType(), item.sourceItemId(), item.amount()))
                        .collect(Collectors.toSet())
                        .equals(requested);
    }

    /** 2단계. 결제에 담긴 미납만 납부 완료로 바꾼다. 결제하는 동안 새로 생긴 미납은 남는다. */
    private void pay(ArrearsPayment payment, ApplyPaymentResultCommand result) {
        OffsetDateTime now = now();
        if (payments.applyIfChecking(payment.getRequestId(), result.getPaymentId(), now) == 0) {
            return;
        }
        for (ApplyPaymentResultCommand.Item item : result.getItems()) {
            Payment paid =
                    new Payment(result.getPaymentId(), item.paymentItemId(), item.amount(), result.getClosedAt());
            if (arrears.payIfClaimed(item.sourceItemId(), payment.getRequestId(), paid) != 1) {
                // 일부만 납부로 바꾸면 낸 돈이 사라진다. 모두 되돌리고 실패로 남긴다
                throw new IllegalStateException("결제 중인 미납이 바뀌어 납부로 반영하지 못했습니다: " + item.sourceItemId());
            }
            payments.savePaymentItemId(payment.getRequestId(), item.sourceItemId(), item.paymentItemId());
        }
        members.addUnpaidCount(payment.getUserId(), -result.getItems().size());
        applyHeldCorrections.execute(payment.getRequestId());
        if (payment.isDelayGuided()) {
            alert(
                    UserAlertType.BIL_PAYMENT_SUCCEEDED,
                    payment,
                    result,
                    now,
                    Map.of(
                            "sourceType",
                            ARREARS_PAYMENT,
                            "paidArrearsCount",
                            result.getItems().size()));
        }
    }

    /**
     * 3단계. 보관한 정정이 없으면 미납의 금액과 상태는 그대로다.
     *
     * <p>확인 중으로 안내한 시민은 결제 화면을 떠났을 수 있어 만료도 알린다. 시민이 직접 취소한 것은 알리지 않는다(5단계, D-BIL-47).
     */
    private void end(ArrearsPayment payment, ApplyPaymentResultCommand result) {
        OffsetDateTime now = now();
        if (payments.endIfChecking(payment.getRequestId(), result.getPaymentId(), now) == 0) {
            return;
        }
        arrears.releaseClaimed(payment.getRequestId());
        applyHeldCorrections.execute(payment.getRequestId());
        if (payment.isDelayGuided() && result.getOutcome() != PaymentOutcome.CANCELED) {
            alert(UserAlertType.BIL_PAYMENT_FAILED, payment, result, now, Map.of("sourceType", ARREARS_PAYMENT));
        }
    }

    /** E1. 이미 끝난 요청에 같은 결과가 다시 온 것이면 할 일이 없다. */
    private void reviewClosed(
            ArrearsPayment payment, List<ArrearsPaymentItem> items, ApplyPaymentResultCommand result) {
        boolean isPaid = result.getOutcome() == PaymentOutcome.SUCCEEDED;
        boolean isApplied = payment.getStatus() == ArrearsPaymentStatus.APPLIED;
        if (isPaid != isApplied) {
            openCase(isPaid ? OpsCaseType.LATE_SUCCESS : OpsCaseType.RESULT_MISMATCH, result, payment, items);
        }
    }

    private void alert(
            UserAlertType type,
            ArrearsPayment payment,
            ApplyPaymentResultCommand result,
            OffsetDateTime now,
            Map<String, ?> params) {
        alerts.requestUserAlert(new UserAlert(
                type,
                payment.getUserId(),
                payment.getTenantId(),
                result.getPaymentId(),
                result.getPaymentId(),
                now,
                params));
    }

    private void openCase(
            OpsCaseType type,
            ApplyPaymentResultCommand result,
            ArrearsPayment payment,
            List<ArrearsPaymentItem> items) {
        Map<String, @Nullable Object> saved = new LinkedHashMap<>();
        saved.put("paymentId", payment.getPaymentId());
        saved.put("status", payment.getStatus().name());
        saved.put("userId", payment.getUserId());
        saved.put("tenantId", payment.getTenantId());
        saved.put(
                "items",
                items.stream()
                        .map(item -> Map.of("arrearsId", item.getArrearsId(), "amount", item.getAmount()))
                        .toList());
        cases.record(
                type,
                OpsCaseTarget.ARREARS_PAYMENT,
                result,
                new PaymentCaseRecorder.Saved(payment.getTenantId(), payment.getUserId(), saved),
                now());
    }

    /** 잠금을 기다린 뒤의 시각 */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    private record RequestedItem(String itemType, String arrearsId, int amount) {}
}
