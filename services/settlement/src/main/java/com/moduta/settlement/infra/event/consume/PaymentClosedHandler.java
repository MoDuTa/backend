package com.moduta.settlement.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.infra.event.consume.dto.PaymentClosedPayload;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-01 결제 종료를 받아 F-SET-04 수납 반영을 부른다. 성공하지 않은 결제는 받은 돈이 없어 아무것도 하지 않는다. */
@Component
@RequiredArgsConstructor
public class PaymentClosedHandler {

    private static final EventType<PaymentClosedPayload> TYPE =
            new EventType<>("EV-PAY-01", 1, PaymentClosedPayload.class);

    private final EventProcessor events;
    private final ReflectCollection reflectCollection;

    /** 결제가 끝난 결과. 모르는 값은 처리한 것으로 끝내면 받은 돈이 빠질 수 있어 실패 토픽에 남긴다. */
    private enum Status {
        SUCCEEDED,
        FAILED,
        CANCELED,
        EXPIRED
    }

    @KafkaListener(topics = "central.payment.payment-closed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload))
                        .ifPresent(reflectCollection::execute));
    }

    private static Optional<ReflectCollectionCommand> toCommand(String tenantId, PaymentClosedPayload payload) {
        if (Status.valueOf(PayloadReader.require(payload.getStatus(), "status")) != Status.SUCCEEDED) {
            return Optional.empty();
        }
        List<PaymentClosedPayload.@Nullable Item> items = PayloadReader.require(payload.getItems(), "items");
        if (items.isEmpty()) {
            throw new IllegalArgumentException("성공한 결제에 항목이 없습니다");
        }
        return Optional.of(ReflectCollectionCommand.builder()
                .paymentId(PayloadReader.requireId(payload.getPaymentId(), "paymentId"))
                .tenantId(tenantId)
                .closedAt(PayloadReader.require(payload.getClosedAt(), "closedAt"))
                .items(items.stream().map(PaymentClosedHandler::toItem).toList())
                .source(RecordSource.EVENT)
                .build());
    }

    private static ReflectCollectionCommand.Item toItem(PaymentClosedPayload.@Nullable Item received) {
        PaymentClosedPayload.Item item = PayloadReader.require(received, "items[]");
        return new ReflectCollectionCommand.Item(
                PayloadReader.requireId(item.getPaymentItemId(), "paymentItemId"),
                ItemType.valueOf(PayloadReader.require(item.getItemType(), "itemType")),
                item.getAmount(),
                item.getCardAmount(),
                item.getMileageAmount());
    }
}
