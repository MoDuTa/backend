package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.pass.ApplyPaymentResult;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.infra.event.consume.dto.PaymentClosedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-01 결제 종료를 받아 F-BIL-18 결제 종료와 청구 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class PaymentClosedHandler {

    private static final EventType<PaymentClosedPayload> TYPE =
            new EventType<>("EV-PAY-01", 1, PaymentClosedPayload.class);
    private static final String PASS_PURCHASE = "PASS_PURCHASE";

    private final EventProcessor events;
    private final ApplyPaymentResult applyPaymentResult;

    @KafkaListener(topics = "central.payment.payment-closed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyPaymentResult.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload))));
    }

    private static ApplyPaymentResultCommand toCommand(String tenantId, PaymentClosedPayload payload) {
        if (!PASS_PURCHASE.equals(payload.getSourceType())) {
            // 미납 납부는 아직 반영하지 못한다. 처리한 것으로 끝내면 낸 돈이 사라지므로 실패 토픽에 남긴다
            throw new IllegalArgumentException("아직 반영하지 못하는 결제입니다: " + payload.getSourceType());
        }
        @Nullable List<PaymentClosedPayload.Item> items = payload.getItems();
        return ApplyPaymentResultCommand.of(
                payload.getPaymentId(),
                payload.getSourceId(),
                payload.getUserId(),
                tenantId,
                payload.getStatus(),
                payload.getClosedAt(),
                items == null
                        ? null
                        : items.stream().map(PaymentClosedHandler::toItem).toList());
    }

    private static ApplyPaymentResultCommand.Item toItem(PaymentClosedPayload.Item item) {
        return ApplyPaymentResultCommand.Item.of(
                item.getPaymentItemId(), item.getItemType(), item.getSourceItemId(), item.getAmount());
    }
}
