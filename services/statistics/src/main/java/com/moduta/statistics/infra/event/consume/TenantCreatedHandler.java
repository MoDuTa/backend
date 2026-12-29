package com.moduta.statistics.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.aggregate.ReflectTenantCreated;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantCreatedCommand;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-01 지자체 생성을 받아 F-STT-03 통계 사전 집계 반영 2단계를 실행한다. */
@Component
@RequiredArgsConstructor
public class TenantCreatedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-TNT-01", 1, Payload.class);

    private final StatisticsEventReader eventReader;
    private final ReflectTenantCreated reflectTenantCreated;

    @KafkaListener(topics = "central.tenant.created")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> reflectTenantCreated.execute(toCommand(event, payload)));
    }

    private static ReflectTenantCreatedCommand toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.matches("[0-9]{3}") || !tenantId.equals(payload.tenantId())) {
            throw new UnreadableEventException("EV-TNT-01 봉투와 본문의 tenantId가 올바르지 않습니다: " + event.eventId());
        }
        if (payload.tenantName() == null
                || payload.tenantName().isBlank()
                || payload.infoChangeNo() == null
                || payload.infoChangeNo() < 1
                || payload.operationStatus() == null
                || payload.appliedNo() == null
                || payload.appliedNo() < 1
                || payload.latestChangeNo() == null
                || payload.latestChangeNo() < payload.appliedNo()
                || payload.appliedAt() == null) {
            throw new UnreadableEventException("EV-TNT-01 필수 필드가 누락되었거나 올바르지 않습니다: " + event.eventId());
        }
        TenantStatus status;
        try {
            status = TenantStatus.valueOf(payload.operationStatus());
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException("EV-TNT-01 알 수 없는 지자체 상태입니다: " + payload.operationStatus());
        }
        return ReflectTenantCreatedCommand.builder()
                .tenantId(tenantId)
                .tenantName(payload.tenantName())
                .infoChangeNo(payload.infoChangeNo())
                .operationStatus(status)
                .appliedNo(payload.appliedNo())
                .latestChangeNo(payload.latestChangeNo())
                .appliedAt(payload.appliedAt().toInstant())
                .build();
    }

    record Payload(
            @Nullable String tenantId,
            @Nullable String tenantName,
            @Nullable Long infoChangeNo,
            @Nullable String operationStatus,
            @Nullable Long appliedNo,
            @Nullable Long latestChangeNo,
            @Nullable OffsetDateTime appliedAt) {}
}
