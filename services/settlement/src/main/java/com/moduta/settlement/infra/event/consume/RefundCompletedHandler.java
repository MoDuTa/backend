package com.moduta.settlement.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.infra.event.consume.dto.RefundCompletedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-02 환불 완료를 받아 F-SET-05 환불 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class RefundCompletedHandler {

    private static final EventType<RefundCompletedPayload> TYPE =
            new EventType<>("EV-PAY-02", 1, RefundCompletedPayload.class);

    private final EventProcessor events;
    private final ReflectRefund reflectRefund;

    @KafkaListener(topics = "central.payment.refund-completed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> reflectRefund.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload))));
    }

    private static ReflectRefundCommand toCommand(String tenantId, RefundCompletedPayload payload) {
        return ReflectRefundCommand.builder()
                .refundId(PayloadReader.requireId(payload.getRefundId(), "refundId"))
                .paymentId(PayloadReader.requireId(payload.getPaymentId(), "paymentId"))
                .paymentItemId(PayloadReader.requireId(payload.getPaymentItemId(), "paymentItemId"))
                .tenantId(tenantId)
                .itemType(ItemType.valueOf(PayloadReader.require(payload.getItemType(), "itemType")))
                .amount(payload.getAmount())
                .cardCancelAmount(payload.getCardCancelAmount())
                .mileageRestoreAmount(payload.getMileageRestoreAmount())
                .completedAt(PayloadReader.require(payload.getCompletedAt(), "completedAt"))
                .source(RecordSource.EVENT)
                .build();
    }
}
