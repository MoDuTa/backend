package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.BeaconCheckEventPort;
import com.moduta.rental.regional.domain.beacon.BeaconSuspicion;
import com.moduta.rental.regional.infra.event.publish.dto.BeaconCheckNeededPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class BeaconCheckEventPublisher implements BeaconCheckEventPort {

    private static final EventType<BeaconCheckNeededPayload> TYPE =
            new EventType<>("EV-RNT-09", 1, BeaconCheckNeededPayload.class);

    private final Outbox outbox;

    @Override
    public void publish(BeaconSuspicion suspicion, OffsetDateTime now) {
        BeaconCheckNeededPayload payload = BeaconCheckNeededPayload.builder()
                .stationId(suspicion.stationId())
                .checkDate(suspicion.checkDate())
                .faultKind(suspicion.faultKind().name())
                .caseCount(suspicion.denials().size())
                .evidence(suspicion.judgementIds())
                .build();
        outbox.add(OutboxEvent.of(TYPE, "beacon-check-needed", suspicion.stationId(), payload)
                .withOccurredAt(now.toInstant()));
    }
}
