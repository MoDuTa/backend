package com.moduta.billing.application.arrears;

import com.moduta.billing.application.charge.ApplyHeldCorrections;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.application.port.AlertPort.UserAlert;
import com.moduta.billing.application.port.AlertPort.UserAlertType;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.arrears.ArrearsRepository;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-BIL-06 미납 요금 납부(3단계, E3, E4). 저장해 둔 미납 결제 요청 번호로 payment에 결제 생성을 요청하고 답을 저장한다.
 *
 * <p>같은 요청 번호로는 결제가 하나만 만들어지므로 답을 모르면 몇 번이든 다시 부른다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Service
@RequiredArgsConstructor
public class RequestArrearsPayment {

    private static final String ARREARS_PAYMENT = "ARREARS_PAYMENT";

    /** 결제 번호를 받은 요청의 결과를 F-BIL-21이 처음 확인하기까지의 시간(기능명세서 0.5) */
    private static final Duration FIRST_CHECK_DELAY = Duration.ofMinutes(5);

    private final MemberRepository members;
    private final ArrearsRepository arrears;
    private final ArrearsPaymentRepository arrearsPayments;
    private final PaymentPort payments;
    private final ApplyArrearsPaymentResult applyArrearsPaymentResult;
    private final ApplyHeldCorrections applyHeldCorrections;
    private final AlertPort alerts;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** 결제 생성의 답을 받지 못했다. 응답과 따로 몇 초 안에 다시 요청한다. */
    public record Unconfirmed(String requestId) {}

    /**
     * 결제 번호가 없는 요청이면 결제 생성을 요청한다.
     *
     * @return 더 요청하지 않아도 되는지. 답을 받지 못했으면 false
     */
    public boolean execute(String requestId) {
        LogContext.businessId(requestId);
        ArrearsPayment payment = arrearsPayments.findById(requestId).orElseThrow();
        if (!payment.isAwaitingPaymentId()) {
            return true;
        }
        List<PaymentPort.ArrearsItem> items = arrearsPayments.findItems(requestId).stream()
                .map(item -> new PaymentPort.ArrearsItem(item.getArrearsId(), item.getAmount()))
                .toList();
        PaymentPort.Creation creation =
                payments.createForArrears(requestId, payment.getUserId(), payment.getTenantId(), items);
        transaction.executeWithoutResult(status -> save(payment, creation));
        return !(creation instanceof PaymentPort.Unconfirmed);
    }

    /** 답을 기다리는 동안 EV-PAY-01이 먼저 반영됐으면 그 결과를 바꾸지 않는다. */
    private void save(ArrearsPayment payment, PaymentPort.Creation creation) {
        switch (creation) {
            case PaymentPort.Created created ->
                arrearsPayments.savePaymentIdIfAwaiting(
                        payment.getRequestId(),
                        created.paymentId(),
                        payment.getRequestedAt().plus(FIRST_CHECK_DELAY));
            case PaymentPort.Closed closed -> {
                applyArrearsPaymentResult.execute(closed.result());
                // 맞지 않는 결과라 반영하지 않았으면 시민은 확인 중으로 안내받는다. 반영했으면 바뀌는 요청이 없다
                arrearsPayments.markDelayGuidedIfAwaiting(payment.getRequestId());
            }
            case PaymentPort.Rejected rejected -> end(payment);
            case PaymentPort.Unconfirmed unconfirmed ->
                arrearsPayments.markDelayGuidedIfAwaiting(payment.getRequestId());
        }
    }

    /** E3. 미납을 다시 낼 수 있게 놓아주고 그동안 보관한 요금 정정을 반영한다. 확인 중으로 안내한 시민은 화면에서 바로 알 수 없어 알린다(D-BIL-47). */
    private void end(ArrearsPayment payment) {
        members.findByIdForUpdate(payment.getUserId());
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        Optional<Boolean> isGuided = arrearsPayments.endRejectedIfAwaiting(payment.getRequestId(), now);
        if (isGuided.isEmpty()) {
            return;
        }
        arrears.releaseClaimed(payment.getRequestId());
        applyHeldCorrections.execute(payment.getRequestId());
        if (isGuided.get()) {
            alerts.requestUserAlert(new UserAlert(
                    UserAlertType.BIL_PAYMENT_FAILED,
                    payment.getUserId(),
                    payment.getTenantId(),
                    payment.getRequestId(),
                    payment.getRequestId(),
                    now,
                    Map.of("sourceType", ARREARS_PAYMENT)));
        }
    }
}
