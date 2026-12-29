package com.moduta.payment.infra.event.publish;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.payment.application.payment.dto.PaymentResult;
import com.moduta.payment.application.port.PaymentEventPort;
import com.moduta.payment.infra.event.publish.dto.PaymentClosedPayload;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PaymentEventPublisher implements PaymentEventPort {

    private static final EventType<PaymentClosedPayload> CLOSED =
            new EventType<>("EV-PAY-01", 1, PaymentClosedPayload.class);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final Outbox outbox;

    @Override
    public void publishClosed(PaymentResult payment) {
        OffsetDateTime closedAt = Objects.requireNonNull(payment.getClosedAt());
        PaymentClosedPayload payload = PaymentClosedPayload.builder()
                .paymentId(payment.getPaymentId())
                .sourceType(payment.getSourceType())
                .sourceId(payment.getSourceId())
                .userId(payment.getUserId())
                .tenantId(payment.getTenantId())
                .status(payment.getStatus())
                .closedAt(closedAt.atZoneSameInstant(KOREA).toOffsetDateTime())
                .items(payment.getItems().stream()
                        .map(PaymentEventPublisher::toItem)
                        .toList())
                .mileageLastSeq(payment.getMileageLastSeq())
                .build();
        outbox.add(OutboxEvent.of(CLOSED, "payment-closed", payment.getPaymentId(), payload)
                .withTenant(new TenantId(payment.getTenantId()))
                .withOccurredAt(closedAt.toInstant()));
    }

    private static PaymentClosedPayload.Item toItem(PaymentResult.Item item) {
        return PaymentClosedPayload.Item.builder()
                .paymentItemId(item.getPaymentItemId())
                .itemType(item.getItemType())
                .sourceItemId(item.getSourceItemId())
                .amount(item.getAmount())
                .cardAmount(item.getCardAmount())
                .mileageAmount(item.getMileageAmount())
                .build();
    }
}
