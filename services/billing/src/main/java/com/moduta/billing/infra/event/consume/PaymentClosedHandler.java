package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.arrears.ApplyArrearsPaymentResult;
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
    private static final String ARREARS_PAYMENT = "ARREARS_PAYMENT";

    private final EventProcessor events;
    private final ApplyPaymentResult applyPaymentResult;
    private final ApplyArrearsPaymentResult applyArrearsPaymentResult;

    @KafkaListener(topics = "central.payment.payment-closed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            ApplyPaymentResultCommand result =
                    PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload));
            if (ARREARS_PAYMENT.equals(payload.getSourceType())) {
                applyArrearsPaymentResult.execute(result);
            } else {
                applyPaymentResult.execute(result);
            }
        });
    }

    private static ApplyPaymentResultCommand toCommand(String tenantId, PaymentClosedPayload payload) {
        if (!PASS_PURCHASE.equals(payload.getSourceType()) && !ARREARS_PAYMENT.equals(payload.getSourceType())) {
            // 처리한 것으로 끝내면 낸 돈이 사라지므로 실패 토픽에 남긴다
            throw new IllegalArgumentException("모르는 원 업무의 결제입니다: " + payload.getSourceType());
        }
        @Nullable List<PaymentClosedPayload.@Nullable Item> items = payload.getItems();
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

    private static ApplyPaymentResultCommand.Item toItem(PaymentClosedPayload.@Nullable Item item) {
        if (item == null) {
            throw new IllegalArgumentException("빈 결제 항목이 왔습니다");
        }
        return ApplyPaymentResultCommand.Item.of(
                item.getPaymentItemId(), item.getItemType(), item.getSourceItemId(), item.getAmount());
    }
}
