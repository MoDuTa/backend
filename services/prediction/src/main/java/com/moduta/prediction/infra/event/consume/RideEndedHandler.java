package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.prediction.application.collect.RecordUsage;
import com.moduta.prediction.domain.usage.UsageEvent;
import com.moduta.prediction.domain.usage.UsageType;
import com.moduta.prediction.infra.event.consume.dto.RideEndedPayload;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-03 대여 종료를 받아 F-PRD-03 재고·이용 기록 남기기를 부른다. 반납으로 끝난 것만 세고, 정정으로 다시 온 것은 세지 않는다. */
@Component
@RequiredArgsConstructor
public class RideEndedHandler {

    private static final EventType<RideEndedPayload> TYPE = new EventType<>("EV-RNT-03", 1, RideEndedPayload.class);
    private static final String RETURNED = "RETURNED";

    private final EventProcessor events;
    private final RecordUsage recordUsage;

    @KafkaListener(topics = "#{@regionTopics.of('rental','ride-ended')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> PayloadReader.read(event, tenantId -> toReturn(tenantId, payload))
                        .ifPresent(recordUsage::execute));
    }

    /** 세지 않는 종료면 비어 있다. */
    private static Optional<UsageEvent> toReturn(String tenantId, RideEndedPayload payload) {
        @Nullable String endReason = payload.getEndReason();
        @Nullable Boolean isCorrection = payload.getCorrection();
        if (endReason == null || isCorrection == null) {
            throw new IllegalArgumentException("대여 종료의 사유나 정정 표시가 없습니다: " + payload.getRentalId());
        }
        if (!endReason.equals(RETURNED) || isCorrection) {
            return Optional.empty();
        }
        return Optional.of(UsageEvent.of(
                tenantId, payload.getRentalId(), UsageType.RETURN, payload.getReturnStationId(), payload.getEndedAt()));
    }
}
