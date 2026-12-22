package com.moduta.station.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.station.application.port.EventOutbox;
import java.time.Instant;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-02·03·12 변경 이력과 함께 저장한다. 발송 및 재시도는 공통 발송기 담당. */
@Component
@RequiredArgsConstructor
public class StationOutbox implements EventOutbox {
    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final JsonMapper json;

    @Override
    public void append(String eventType, String topic, String key, Object payload, Instant occurredAt) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("이벤트는 업무 트랜잭션 안에서 저장해야 합니다.");
        }
        jdbc.sql("""
                INSERT INTO outbox_event(event_id, event_type, schema_version, topic, message_key,
                    tenant_id, payload, occurred_at, status, attempt_count, next_attempt_at)
                VALUES (:id, :type, 1, :topic, :key, :tenant, CAST(:payload AS jsonb),
                    :occurredAt, 'PENDING', 0, :occurredAt)
                """)
                .param("id", numbers.nextUuid())
                .param("type", eventType)
                .param("topic", topic)
                .param("key", key)
                .param("tenant", names.tenantId().orElseThrow().value())
                .param("payload", json.writeValueAsString(payload))
                .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .update();
    }
}
