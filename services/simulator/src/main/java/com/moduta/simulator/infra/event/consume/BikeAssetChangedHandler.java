package com.moduta.simulator.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.simulator.application.device.ApplyBikeChange;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.infra.event.consume.dto.BikeAssetChangedPayload;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-BIK-01 자전거 자산 변경을 받아 F-SIM-11 자산 사본 반영을 부른다. 두 토픽은 순서가 섞여도 큰 버전만 남는다. */
@Component
@RequiredArgsConstructor
public class BikeAssetChangedHandler {

    private static final EventType<BikeAssetChangedPayload> TYPE =
            new EventType<>("EV-BIK-01", 1, BikeAssetChangedPayload.class);

    private final EventProcessor events;
    private final ApplyBikeChange applyBikeChange;

    @KafkaListener(
            topics = {"#{@regionTopics.of('bike','asset-changed')}", "#{@regionTopics.of('bike','asset-changed-bulk')}"
            })
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> applyBikeChange.execute(toSnapshot(event.tenantId(), payload)));
    }

    private static BikeSnapshot toSnapshot(@Nullable String tenantId, BikeAssetChangedPayload payload) {
        if (tenantId == null || !Objects.equals(tenantId, payload.getTenantId())) {
            throw new UnreadableEventException("봉투와 내용의 지자체가 다릅니다: " + payload.getBikeNo());
        }
        try {
            return BikeSnapshot.of(
                    payload.getBikeNo(), tenantId, payload.getCurrentPublicKey(), payload.getBikeVersion());
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException(String.valueOf(e.getMessage()));
        }
    }
}
