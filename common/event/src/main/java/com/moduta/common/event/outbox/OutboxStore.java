package com.moduta.common.event.outbox;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@code outbox_event} 테이블(공통 API·DB 규격 10장) */
final class OutboxStore {

    private final JdbcClient jdbc;

    OutboxStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Row(
            UUID eventId,
            String eventType,
            int schemaVersion,
            String topic,
            String messageKey,
            @Nullable String tenantId,
            String payload,
            Instant occurredAt,
            int attemptCount) {}

    /**
     * 집을 이벤트 종류.
     *
     * @param isExcluded {@code names}를 뺀 나머지를 집는지. 아니면 {@code names}만 집는다
     */
    record EventTypes(Set<String> names, boolean isExcluded) {

        /** 뺄 종류가 없으면 조건을 붙이지 않는다. 빈 조건도 PostgreSQL이 줄 수를 적게 어림해, 줄이 많이 쌓이면 느린 계획을 고른다. */
        private String condition() {
            if (isExcluded && names.isEmpty()) {
                return "";
            }
            return "AND event_type " + (isExcluded ? "<> ALL" : "= ANY") + " (CAST(:types AS text[]))";
        }
    }

    /** 아직 보내지 않은 줄의 수와 가장 오래된 줄이 생긴 시각 */
    record Backlog(long count, @Nullable Instant oldest) {}

    void insert(Row row, Instant now) {
        jdbc.sql("""
                INSERT INTO outbox_event
                    (event_id, event_type, schema_version, topic, message_key, tenant_id, payload, occurred_at,
                     status, attempt_count, next_attempt_at)
                VALUES (:eventId, :eventType, :schemaVersion, :topic, :messageKey, :tenantId, CAST(:payload AS jsonb),
                        :occurredAt, 'PENDING', 0, :now)
                """)
                .param("eventId", row.eventId())
                .param("eventType", row.eventType())
                .param("schemaVersion", row.schemaVersion())
                .param("topic", row.topic())
                .param("messageKey", row.messageKey())
                .param("tenantId", row.tenantId(), Types.VARCHAR)
                .param("payload", row.payload())
                .param("occurredAt", utc(row.occurredAt()))
                .param("now", utc(now))
                .update();
    }

    /**
     * 보낼 때가 된 줄을 잠근다. 같은 토픽의 같은 메시지 키에 더 앞선 줄이 기다리면 종류가 달라도 집지 않고, 다른 pod가 잡은 줄은 건너뛴다.
     *
     * @param types 집을 이벤트 종류
     * @param excludedTopics 집지 않을 토픽
     */
    List<Row> lockDue(Instant now, EventTypes types, Set<String> excludedTopics, int limit) {
        return jdbc.sql("""
                SELECT event_id, event_type, schema_version, topic, message_key, tenant_id, payload, occurred_at,
                       attempt_count
                FROM outbox_event o
                WHERE status = 'PENDING' AND next_attempt_at <= :now %s
                  AND topic <> ALL (CAST(:excludedTopics AS text[]))
                  AND NOT EXISTS (
                      SELECT 1 FROM outbox_event earlier
                      WHERE earlier.status = 'PENDING' AND earlier.topic = o.topic
                        AND earlier.message_key = o.message_key AND earlier.event_id < o.event_id)
                ORDER BY next_attempt_at, event_id
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
                """.formatted(types.condition()))
                .param("now", utc(now))
                .param("types", types.names().toArray(String[]::new))
                .param("excludedTopics", excludedTopics.toArray(String[]::new))
                .param("limit", limit)
                .query((row, number) -> new Row(
                        row.getObject("event_id", UUID.class),
                        row.getString("event_type"),
                        row.getInt("schema_version"),
                        row.getString("topic"),
                        row.getString("message_key"),
                        row.getString("tenant_id"),
                        row.getString("payload"),
                        row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                        row.getInt("attempt_count")))
                .list();
    }

    void markSent(List<UUID> eventIds, Instant now) {
        jdbc.sql("""
                UPDATE outbox_event
                SET status = 'SENT', attempt_count = attempt_count + 1, next_attempt_at = NULL, sent_at = :now
                WHERE event_id IN (:eventIds)
                """).param("now", utc(now)).param("eventIds", eventIds).update();
    }

    void postpone(UUID eventId, Instant nextAttemptAt) {
        jdbc.sql("""
                UPDATE outbox_event SET attempt_count = attempt_count + 1, next_attempt_at = :next
                WHERE event_id = :eventId
                """)
                .param("next", utc(nextAttemptAt))
                .param("eventId", eventId)
                .update();
    }

    void markFailed(UUID eventId) {
        jdbc.sql("""
                UPDATE outbox_event SET status = 'FAILED', attempt_count = attempt_count + 1, next_attempt_at = NULL
                WHERE event_id = :eventId
                """).param("eventId", eventId).update();
    }

    boolean reopen(UUID eventId, Instant now) {
        return jdbc.sql("""
                        UPDATE outbox_event
                        SET status = 'PENDING', attempt_count = 0, next_attempt_at = :now, sent_at = NULL
                        WHERE event_id = :eventId AND status IN ('SENT', 'FAILED')
                        """).param("now", utc(now)).param("eventId", eventId).update() == 1;
    }

    /** 보내지 못한 줄을 모두 다시 보낼 줄로 바꾼다. */
    int reopenFailed(Instant now) {
        return jdbc.sql("""
                UPDATE outbox_event SET status = 'PENDING', attempt_count = 0, next_attempt_at = :now
                WHERE status = 'FAILED'
                """).param("now", utc(now)).update();
    }

    Backlog backlog() {
        return jdbc.sql("SELECT count(*), min(created_at) FROM outbox_event WHERE status = 'PENDING'")
                .query((row, number) -> {
                    OffsetDateTime oldest = row.getObject(2, OffsetDateTime.class);
                    return new Backlog(row.getLong(1), oldest == null ? null : oldest.toInstant());
                })
                .single();
    }

    /** 보낸 지 오래된 줄을 지운다. 보내지 못한 줄은 남긴다. 고른 뒤에 다시 보내기로 바뀐 줄을 지우지 않게 조건을 바깥에도 건다. */
    int deleteSentBefore(Instant time, int limit) {
        return jdbc.sql("""
                DELETE FROM outbox_event
                WHERE status = 'SENT' AND sent_at < :time
                  AND event_id IN (
                      SELECT event_id FROM outbox_event WHERE status = 'SENT' AND sent_at < :time LIMIT :limit)
                """).param("time", utc(time)).param("limit", limit).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
