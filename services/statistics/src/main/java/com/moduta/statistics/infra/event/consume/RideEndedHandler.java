package com.moduta.statistics.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.statistics.application.aggregate.ReflectRideEnded;
import com.moduta.statistics.application.aggregate.dto.ReflectRideEndedCommand;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-03 대여 종료를 받아 F-STT-03 통계 사전 집계 반영 1단계를 실행한다. */
@Component
@RequiredArgsConstructor
public class RideEndedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-RNT-03", 1, Payload.class);

    private final StatisticsEventReader eventReader;
    private final ReflectRideEnded reflectRideEnded;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'ride-ended')}")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> reflectRideEnded.execute(toCommand(event, payload)));
    }

    private static ReflectRideEndedCommand toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.matches("[0-9]{3}")) {
            throw new UnreadableEventException("EV-RNT-03 봉투의 tenantId 형식이 올바르지 않습니다: " + event.eventId());
        }
        if (payload.rentalId() == null
                || !payload.rentalId().startsWith(tenantId + "-")
                || payload.userId() == null
                || payload.userId().isBlank()
                || payload.startedAt() == null
                || payload.isNoCharge() == null
                || payload.isCorrection() == null) {
            throw new UnreadableEventException("EV-RNT-03 필수 필드가 누락되었거나 올바르지 않습니다: " + event.eventId());
        }
        return ReflectRideEndedCommand.builder()
                .tenantId(tenantId)
                .rentalId(payload.rentalId())
                .userId(payload.userId())
                .startedAt(payload.startedAt().toInstant())
                .noCharge(payload.isNoCharge())
                .correction(payload.isCorrection())
                .build();
    }

    record Payload(
            @Nullable String rentalId,
            @Nullable String userId,
            @Nullable OffsetDateTime startedAt,
            @Nullable Boolean isNoCharge,
            @Nullable Boolean isCorrection) {}
}
