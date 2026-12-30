package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.infra.event.consume.PayloadReader.require;

import com.moduta.billing.application.pass.ConfirmPassUsage;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.infra.event.consume.dto.RentConfirmedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-01 대여 확정을 받아 F-BIL-16 대여 확정과 이용권 유효기간 시작을 부른다. */
@Component
@RequiredArgsConstructor
public class RentConfirmedHandler {

    private static final EventType<RentConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-01", 1, RentConfirmedPayload.class);

    private final EventProcessor events;
    private final ConfirmPassUsage confirmPassUsage;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'rent-confirmed')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> PayloadReader.apply(
                        PayloadReader.readRental(event, tenantId -> toCommand(tenantId, payload)),
                        confirmPassUsage::execute));
    }

    private static ConfirmPassUsageCommand toCommand(String tenantId, RentConfirmedPayload payload) {
        return ConfirmPassUsageCommand.builder()
                .tenantId(tenantId)
                .rentalId(require(payload.getRentalId(), "rentalId"))
                .rentRequestId(require(payload.getRentRequestId(), "rentRequestId"))
                .userId(require(payload.getUserId(), "userId"))
                .passId(require(payload.getPassId(), "passId"))
                .startedAt(require(payload.getStartedAt(), "startedAt"))
                .build();
    }
}
