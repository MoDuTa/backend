package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.prediction.application.copy.ApplyStationChange;
import com.moduta.prediction.application.copy.RestoreTenantCopy;
import com.moduta.prediction.domain.copy.StationSnapshot;
import com.moduta.prediction.infra.event.consume.dto.StationChangedPayload;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-STN-01 대여소 변경을 받아 F-PRD-04 예측 대상 사본 반영을 부른다. 두 토픽은 순서가 섞여도 큰 버전만 남는다. */
@Component
@RequiredArgsConstructor
public class StationChangedHandler {

    private static final EventType<StationChangedPayload> TYPE =
            new EventType<>("EV-STN-01", 1, StationChangedPayload.class);

    private final EventProcessor events;
    private final ApplyStationChange applyStationChange;
    private final RestoreTenantCopy restoreTenantCopy;

    /** 지자체 사본은 이벤트 처리 트랜잭션을 끝낸 뒤 채운다. 다른 지자체의 이벤트는 버려지므로 묻지도 않는다. */
    @KafkaListener(
            topics = {
                "#{@regionTopics.of('station','station-changed')}",
                "#{@regionTopics.of('station','station-changed-bulk')}"
            })
    public void handle(EventEnvelope event) {
        AtomicBoolean isOwn = new AtomicBoolean();
        events.process(event, TYPE, payload -> {
            applyStationChange.execute(
                    PayloadReader.read(event, payload.getTenantId(), tenantId -> toSnapshot(tenantId, payload)));
            isOwn.set(true);
        });
        if (isOwn.get()) {
            restoreTenantCopy.execute();
        }
    }

    private static StationSnapshot toSnapshot(String tenantId, StationChangedPayload payload) {
        return StationSnapshot.of(
                tenantId,
                payload.getStationId(),
                payload.getStationVersion(),
                payload.getStationName(),
                payload.getChangedAt(),
                payload.getLatitude(),
                payload.getLongitude(),
                payload.getRackCount(),
                payload.getStatus());
    }
}
