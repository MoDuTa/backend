package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.ConfirmMovedBeacons;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import com.moduta.rental.regional.infra.event.consume.dto.StationChangedPayload;
import java.util.ArrayList;
import java.util.List;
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
    private final ConfirmMovedBeacons confirmMovedBeacons;

    /** 비콘을 다른 대여소에서 옮겼으면 이벤트 처리 트랜잭션을 끝낸 뒤 원본에 확인한다. */
    @KafkaListener(
            topics = {
                "#{@regionTopics.of('station','station-changed')}",
                "#{@regionTopics.of('station','station-changed-bulk')}"
            })
    public void handle(EventEnvelope event) {
        List<String> movedBeaconIds = new ArrayList<>();
        events.process(event, TYPE, payload -> {
            StationSnapshot station =
                    PayloadReader.read(event, payload.getTenantId(), tenantId -> toSnapshot(tenantId, payload));
            movedBeaconIds.addAll(applyStationChange.execute(station, false).movedBeaconIds());
        });
        confirmMovedBeacons.execute(movedBeaconIds);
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
