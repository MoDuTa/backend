package com.moduta.statistics.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.statistics.application.aggregate.ReflectTenantInfoChanged;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantInfoChangedCommand;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-03 지자체 이름 등 기본 정보 변경을 받아 F-STT-03 통계 사전 집계 반영 4단계를 실행한다. */
@Component
@RequiredArgsConstructor
public class TenantInfoChangedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-TNT-03", 1, Payload.class);

    private final StatisticsEventReader eventReader;
    private final ReflectTenantInfoChanged reflectTenantInfoChanged;

    @KafkaListener(topics = "central.tenant.info-changed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> reflectTenantInfoChanged.execute(toCommand(event, payload)));
    }

    private static ReflectTenantInfoChangedCommand toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.matches("[0-9]{3}") || !tenantId.equals(payload.tenantId())) {
            throw new UnreadableEventException("EV-TNT-03 봉투와 본문의 tenantId가 올바르지 않습니다: " + event.eventId());
        }
        if (payload.tenantName() == null
                || payload.tenantName().isBlank()
                || payload.infoChangeNo() == null
                || payload.infoChangeNo() < 1) {
            throw new UnreadableEventException("EV-TNT-03 필수 필드가 누락되었거나 올바르지 않습니다: " + event.eventId());
        }
        return ReflectTenantInfoChangedCommand.builder()
                .tenantId(tenantId)
                .tenantName(payload.tenantName())
                .infoChangeNo(payload.infoChangeNo())
                .build();
    }

    record Payload(
            @Nullable String tenantId,
            @Nullable String tenantName,
            @Nullable Long infoChangeNo) {}
}
