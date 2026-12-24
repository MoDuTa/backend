package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.infra.event.consume.dto.BikeAssetChangedPayload;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-BIK-01 자전거 자산 변경을 받아 F-RNT-26 사본 갱신·대조를 부른다. 두 토픽은 순서가 섞여도 큰 버전만 남는다. */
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
        events.process(
                event,
                TYPE,
                payload -> applyBikeChange.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toSnapshot(tenantId, payload))));
    }

    private static BikeSnapshot toSnapshot(String tenantId, BikeAssetChangedPayload payload) {
        @Nullable List<BikeAssetChangedPayload.@Nullable Reason> reasons = payload.getReasons();
        return BikeSnapshot.of(
                tenantId,
                payload.getBikeNo(),
                payload.getBikeVersion(),
                payload.getOperationStatus(),
                payload.getCurrentPublicKey(),
                payload.getPreviousPublicKey(),
                payload.getPreviousKeyExpiresAt(),
                reasons == null
                        ? null
                        : reasons.stream()
                                .map(BikeAssetChangedHandler::toReason)
                                .toList());
    }

    private static BikeSnapshot.Reason toReason(BikeAssetChangedPayload.@Nullable Reason reason) {
        if (reason == null) {
            throw new IllegalArgumentException("사용 제한 사유에 빈 값이 있습니다");
        }
        return BikeSnapshot.Reason.of(
                reason.getReasonType(), reason.getBasisId(), reason.getAppliedSeq(), reason.getActive());
    }
}
