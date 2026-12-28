package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.mileage.application.earn.ProcessRideEndedEarn;
import com.moduta.mileage.application.earn.ProcessRideEndedEarn.Command;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-03 대여 종료를 받아 F-MIL-06 반납 완료 마일리지 적립을 실행한다. */
@Component
@RequiredArgsConstructor
public class RideEndedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-RNT-03", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final ProcessRideEndedEarn processRideEndedEarn;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'ride-ended')}")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> processRideEndedEarn.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new UnreadableEventException("EV-RNT-03 봉투에 tenantId가 없습니다: " + event.eventId());
        }
        if (payload.rentalId() == null
                || payload.rentalId().isBlank()
                || payload.userId() == null
                || payload.userId().isBlank()
                || payload.startedAt() == null
                || payload.rentStationId() == null
                || payload.rentStationId().isBlank()
                || payload.endReason() == null
                || payload.endReason().isBlank()) {
            throw new UnreadableEventException("EV-RNT-03 필수 필드가 누락되었습니다: " + event.eventId());
        }
        return new Command(
                tenantId,
                event.occurredAt().toInstant(),
                payload.rentalId(),
                payload.userId(),
                payload.startedAt().toInstant(),
                payload.rentStationId(),
                payload.dueAt() == null ? null : payload.dueAt().toInstant(),
                payload.endedAt() == null ? null : payload.endedAt().toInstant(),
                payload.returnStationId(),
                payload.endReason(),
                Boolean.TRUE.equals(payload.isLateReturn()),
                Boolean.TRUE.equals(payload.isCorrection()));
    }

    record Payload(
            @Nullable String rentalId,
            @Nullable String userId,
            @Nullable OffsetDateTime startedAt,
            @Nullable String rentStationId,
            @Nullable OffsetDateTime dueAt,
            @Nullable OffsetDateTime endedAt,
            @Nullable String returnStationId,
            @Nullable String endReason,
            @Nullable Boolean isLateReturn,
            @Nullable Boolean isCorrection) {}
}
