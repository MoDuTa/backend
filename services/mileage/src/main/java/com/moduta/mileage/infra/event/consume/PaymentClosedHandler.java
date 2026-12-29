package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.mileage.application.payment.ClosePaymentMileage;
import com.moduta.mileage.application.payment.ClosePaymentMileage.Command;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-01 결제 종료를 받아 F-MIL-07 보류 확정 또는 해제를 실행한다. */
@Component
@RequiredArgsConstructor
public class PaymentClosedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-PAY-01", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final ClosePaymentMileage closePaymentMileage;

    @KafkaListener(topics = "central.payment.payment-closed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> closePaymentMileage.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        if (payload.paymentId() == null
                || payload.paymentId().isBlank()
                || payload.userId() == null
                || payload.userId().isBlank()
                || payload.tenantId() == null
                || payload.tenantId().isBlank()
                || payload.status() == null
                || payload.status().isBlank()) {
            throw new UnreadableEventException("EV-PAY-01 필수 필드가 누락되었습니다: " + event.eventId());
        }
        return new Command(
                payload.paymentId(),
                payload.userId(),
                payload.tenantId(),
                payload.status(),
                payload.closedAt() == null ? null : payload.closedAt().toInstant(),
                payload.mileageLastSeq(),
                "EVENT");
    }

    record Payload(
            @Nullable String paymentId,
            @Nullable String userId,
            @Nullable String tenantId,
            @Nullable String status,
            @Nullable OffsetDateTime closedAt,
            @Nullable Long mileageLastSeq) {}
}
