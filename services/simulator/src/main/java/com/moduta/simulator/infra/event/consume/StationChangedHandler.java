package com.moduta.simulator.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.simulator.application.device.ApplyStationChange;
import com.moduta.simulator.domain.copy.StationSnapshot;
import com.moduta.simulator.infra.event.consume.dto.StationChangedPayload;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-STN-01 대여소 변경을 받아 F-SIM-11 자산 사본 반영을 부른다. 두 토픽은 순서가 섞여도 큰 버전만 남는다. */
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
        events.process(event, TYPE, payload -> applyStationChange.execute(toSnapshot(event.tenantId(), payload)));
    }

    private static StationSnapshot toSnapshot(@Nullable String tenantId, StationChangedPayload payload) {
        if (tenantId == null || !Objects.equals(tenantId, payload.getTenantId())) {
            throw new UnreadableEventException("봉투와 내용의 지자체가 다릅니다: " + payload.getStationId());
        }
        try {
            return StationSnapshot.of(
                    payload.getStationId(),
                    tenantId,
                    payload.getLatitude(),
                    payload.getLongitude(),
                    payload.getStatus(),
                    payload.getRackCount(),
                    payload.getStationVersion(),
                    payload.getBeaconIds());
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException(String.valueOf(e.getMessage()));
        }
    }
}
