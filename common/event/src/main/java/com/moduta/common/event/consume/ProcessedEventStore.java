package com.moduta.common.event.consume;

import com.moduta.common.event.EventEnvelope;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@code processed_event} 테이블(공통 API·DB 규격 10장) */
final class ProcessedEventStore {

    private final JdbcClient jdbc;

    ProcessedEventStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 처리한 이벤트로 남긴다. 다른 pod가 같은 이벤트를 처리 중이면 끝날 때까지 기다린다.
     *
     * @return 처음 온 이벤트면 true
     */
    boolean insertIfAbsent(EventEnvelope event, Instant now) {
        return jdbc.sql("""
                        INSERT INTO processed_event (event_id, event_type, processed_at)
                        VALUES (:eventId, :eventType, :now)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                        .param("eventId", event.eventId())
                        .param("eventType", event.eventType())
                        .param("now", now.atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }

    int deleteProcessedBefore(Instant time, int limit) {
        return jdbc.sql("""
                DELETE FROM processed_event WHERE event_id IN (
                    SELECT event_id FROM processed_event WHERE processed_at < :time LIMIT :limit)
                """)
                .param("time", time.atOffset(ZoneOffset.UTC))
                .param("limit", limit)
                .update();
    }
}
