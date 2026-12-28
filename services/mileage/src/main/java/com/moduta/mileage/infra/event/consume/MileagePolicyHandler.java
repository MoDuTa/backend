package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.mileage.application.target.ApplyMileagePolicy;
import com.moduta.mileage.application.target.ApplyMileagePolicy.Command;
import com.moduta.mileage.application.target.ApplyMileagePolicy.StationPolicyItem;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PRD-01 마일리지 정책을 받아 F-MIL-05 마일리지 대상 대여소 판정을 실행한다. */
@Component
@RequiredArgsConstructor
public class MileagePolicyHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-PRD-01", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final ApplyMileagePolicy applyMileagePolicy;

    @KafkaListener(topics = "#{@regionTopics.of('prediction', 'mileage-policy')}")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> applyMileagePolicy.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.equals(payload.tenantId())) {
            throw new UnreadableEventException("EV-PRD-01 봉투와 본문의 tenantId가 다릅니다: " + event.eventId());
        }
        if (payload.policySeq() == null
                || payload.policyId() == null
                || payload.policyId().isBlank()
                || payload.baseAt() == null
                || payload.validFrom() == null
                || payload.validUntil() == null) {
            throw new UnreadableEventException("EV-PRD-01 필수 필드가 누락되었습니다: " + event.eventId());
        }
        String modelVersion = (payload.policyModelVersion() == null
                        || payload.policyModelVersion().isBlank())
                ? "NONE"
                : payload.policyModelVersion();
        List<StationPolicyItem> stations = payload.stations() == null
                ? List.of()
                : payload.stations().stream()
                        .map(s -> {
                            if (s.stationId() == null || s.stationId().isBlank()) {
                                throw new UnreadableEventException("EV-PRD-01 stationId가 비어 있습니다.");
                            }
                            return new StationPolicyItem(
                                    s.stationId(),
                                    Boolean.TRUE.equals(s.isRentPaid()),
                                    s.rentAmount(),
                                    Boolean.TRUE.equals(s.isReturnPaid()),
                                    s.returnAmount());
                        })
                        .toList();
        return new Command(
                tenantId,
                payload.policySeq(),
                payload.policyId(),
                modelVersion,
                payload.baseAt().toInstant(),
                payload.validFrom().toInstant(),
                payload.validUntil().toInstant(),
                stations);
    }

    record Payload(
            @Nullable String tenantId,
            @Nullable OffsetDateTime baseAt,
            @Nullable Long policySeq,
            @Nullable String policyId,
            @Nullable String policyModelVersion,
            @Nullable OffsetDateTime validFrom,
            @Nullable OffsetDateTime validUntil,
            @Nullable List<StationPayload> stations) {}

    record StationPayload(
            @Nullable String stationId,
            @Nullable Boolean isRentPaid,
            @Nullable BigDecimal rentAmount,
            @Nullable Boolean isReturnPaid,
            @Nullable BigDecimal returnAmount) {}
}
