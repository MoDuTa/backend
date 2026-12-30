package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.domain.rental.FeeConfirmation;
import com.moduta.rental.regional.infra.event.publish.dto.FeeConfirmedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FeeEventPublisher implements FeeEventPort {

    private static final EventType<FeeConfirmedPayload> TYPE =
            new EventType<>("EV-RNT-02", 1, FeeConfirmedPayload.class);

    private final Outbox outbox;

    @Override
    public void publishConfirmed(FeeConfirmation fee) {
        FeeConfirmedPayload payload = FeeConfirmedPayload.builder()
                .rentalId(fee.rentalId())
                .rentRequestId(fee.rentalId())
                .userId(fee.userId())
                .passId(fee.passId())
                .feeRevision(fee.revision())
                .amount(fee.amount())
                .endReason(fee.endReason())
                .startedAt(KoreanTime.of(fee.startedAt().toInstant()))
                .endedAt(KoreanTime.of(fee.endedAt().toInstant()))
                .returnStationId(fee.returnStationId())
                .noCharge(fee.isNoCharge())
                .correctionCause(fee.correctionCause())
                .policyVersion(fee.policyVersion())
                .build();
        outbox.add(OutboxEvent.of(TYPE, "fee-confirmed", fee.rentalId(), payload)
                .withOccurredAt(fee.confirmedAt().toInstant()));
    }
}
