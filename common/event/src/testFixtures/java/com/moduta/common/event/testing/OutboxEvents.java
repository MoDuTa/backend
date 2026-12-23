package com.moduta.common.event.testing;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 아웃박스에 들어간 이벤트를 확인한다. */
public final class OutboxEvents {

    private static final JsonMapper JSON = new JsonMapper();

    private OutboxEvents() {}

    /** 아웃박스의 한 줄 */
    public record Saved(
            String eventId,
            String eventType,
            int schemaVersion,
            String topic,
            String messageKey,
            @Nullable String tenantId,
            JsonNode payload,
            String status,
            int attemptCount) {}

    /** 넣은 순서대로 모두 */
    public static List<Saved> all(JdbcClient jdbc) {
        return jdbc.sql("SELECT * FROM outbox_event ORDER BY event_id")
                .query((row, number) -> new Saved(
                        row.getString("event_id"),
                        row.getString("event_type"),
                        row.getInt("schema_version"),
                        row.getString("topic"),
                        row.getString("message_key"),
                        row.getString("tenant_id"),
                        JSON.readTree(row.getString("payload")),
                        row.getString("status"),
                        row.getInt("attempt_count")))
                .list();
    }

    public static List<Saved> ofType(JdbcClient jdbc, String eventType) {
        return all(jdbc).stream()
                .filter(event -> event.eventType().equals(eventType))
                .toList();
    }
}
