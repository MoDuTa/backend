package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import com.moduta.rental.regional.infra.event.consume.dto.StationChangedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-STN-01 대여소 변경을 받아 F-RNT-26 사본 갱신·대조를 부른다. 두 토픽은 순서가 섞여도 큰 버전만 남는다. */
@Component
@RequiredArgsConstructor
public class StationChangedHandler {

    private static final EventType<StationChangedPayload> TYPE =
            new EventType<>("EV-STN-01", 1, StationChangedPayload.class);

    private final EventProcessor events;
    private final ApplyStationChange applyStationChange;

    @KafkaListener(
            topics = {
                "#{@regionTopics.of('station','station-changed')}",
                "#{@regionTopics.of('station','station-changed-bulk')}"
            })
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyStationChange.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toSnapshot(tenantId, payload)),
                        false));
    }

    private static StationSnapshot toSnapshot(String tenantId, StationChangedPayload payload) {
        return StationSnapshot.of(
                tenantId,
                payload.getStationId(),
                payload.getStationVersion(),
                payload.getLatitude(),
                payload.getLongitude(),
                payload.getStatus(),
                payload.getBeaconIds());
    }
}
