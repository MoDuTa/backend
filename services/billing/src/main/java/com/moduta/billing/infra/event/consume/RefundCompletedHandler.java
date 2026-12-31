package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.application.pass.ApplyPassRefundResult;
import com.moduta.billing.infra.event.consume.dto.RefundCompletedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-02 환불 완료를 받아 F-BIL-19 환불 최종 결과 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class RefundCompletedHandler {

    private static final EventType<RefundCompletedPayload> TYPE =
            new EventType<>("EV-PAY-02", 1, RefundCompletedPayload.class);

    /** 이용권 환불과 차액 환불의 항목 종류 */
    private static final String PASS = "PASS";

    private static final String ARREARS = "ARREARS";

    private final EventProcessor events;
    private final ApplyDiffRefundResult applyDiffRefundResult;
    private final ApplyPassRefundResult applyPassRefundResult;

    @KafkaListener(topics = "central.payment.refund-completed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            ApplyRefundResultCommand command =
                    PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload));
            if (PASS.equals(payload.getItemType())) {
                applyPassRefundResult.execute(command);
            } else {
                applyDiffRefundResult.execute(command);
            }
        });
    }

    private static ApplyRefundResultCommand toCommand(String tenantId, RefundCompletedPayload payload) {
        if (!PASS.equals(payload.getItemType()) && !ARREARS.equals(payload.getItemType())) {
            throw new IllegalArgumentException("모르는 종류의 환불입니다: " + payload.getItemType());
        }
        return ApplyRefundResultCommand.fromEvent(
                payload.getRefundReasonId(),
                payload.getPaymentId(),
                payload.getPaymentItemId(),
                PayloadReader.require(payload.getUserId(), "userId"),
                tenantId,
                Completed.of(
                        payload.getRefundId(),
                        payload.getAmount(),
                        payload.getCardCancelAmount(),
                        payload.getMileageRestoreAmount(),
                        payload.getCompletedAt()));
    }
}
