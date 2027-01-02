package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.device.EventRef;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 신고를 처리할 때 보는 단말 기록(ERD 3.9·3.18). 번호의 소속이 틀린 사건은 보지 않는다. */
@Repository
@RequiredArgsConstructor
public class RentalEvidenceRepository {

    /** 단말의 앞뒤({@link EventOrder}). 승인한 단말이 지금도 달려 있으면 모두 2다. */
    private static final String DEVICE_ORDER = """
            CASE WHEN e.device_key = b.current_public_key THEN 2
                 WHEN e.device_key = q.device_key THEN 0
                 ELSE 1 END
            """;

    private final JdbcClient jdbc;

    public Optional<LastLock> findLastLock(String rentalId) {
        return jdbc.sql("SELECT e.*, " + DEVICE_ORDER + """
                    AS device_order
                FROM lock_judgement e
                JOIN rental r ON r.rental_id = e.rental_id
                JOIN rent_request q ON q.rent_request_id = r.rental_id
                LEFT JOIN bike_copy b ON b.bike_no = r.bike_no
                WHERE e.rental_id = :rentalId
                ORDER BY device_order DESC, e.event_seq DESC
                LIMIT 1
                """)
                .param("rentalId", rentalId)
                .query((rs, row) -> new LastLock(
                        new EventOrder(rs.getInt("device_order"), rs.getLong("event_seq")),
                        rs.getObject("locked_at", OffsetDateTime.class),
                        rs.getString("result"),
                        rs.getString("deny_reason"),
                        rs.getString("station_id"),
                        rs.getObject("distance_m", Integer.class)))
                .optional();
    }

    /** 이 잠금이 그 대여의 마지막 잠금이고 그 뒤에 풀린 기록이 없는지. 판정을 남긴 잠금만 본다. */
    public boolean isFinalLock(String rentalId, EventRef lock) {
        EventOrder order = findOrder(rentalId, lock);
        return findLastLock(rentalId).orElseThrow().order().equals(order)
                && findUnlocks(rentalId).stream()
                        .noneMatch(unlock -> unlock.order().compareTo(order) > 0);
    }

    private EventOrder findOrder(String rentalId, EventRef lock) {
        return jdbc.sql("SELECT e.event_seq, " + DEVICE_ORDER + """
                    AS device_order
                FROM lock_judgement e
                JOIN rental r ON r.rental_id = e.rental_id
                JOIN rent_request q ON q.rent_request_id = r.rental_id
                LEFT JOIN bike_copy b ON b.bike_no = r.bike_no
                WHERE e.rental_id = :rentalId AND e.device_key = :key AND e.event_seq = :eventSeq
                """)
                .param("rentalId", rentalId)
                .param("key", lock.key().bytes())
                .param("eventSeq", lock.eventSeq())
                .query((rs, row) -> new EventOrder(rs.getInt("device_order"), rs.getLong("event_seq")))
                .single();
    }

    /** 풀린 기록. 열림을 확인한 기록과 열린 것으로 보고 반영한 해제 실행만 보고, 센서 오류는 보지 않는다. */
    public List<UnlockRecord> findUnlocks(String rentalId) {
        return jdbc.sql("SELECT e.event_seq, e.occurred_to, " + DEVICE_ORDER + """
                    AS device_order,
                    e.event_type = 'TEMP_UNLOCK' OR e.content ->> 'purpose' = 'TEMP_UNLOCK' AS is_temporary,
                    COALESCE(e.occurred_from, p.occurred_from) AS earliest_known_at,
                    COALESCE(e.occurred_to, p.occurred_to) AS latest_known_at
                FROM device_event e
                JOIN rental r ON r.rental_id = e.rental_id
                JOIN rent_request q ON q.rent_request_id = r.rental_id
                LEFT JOIN bike_copy b ON b.bike_no = r.bike_no
                LEFT JOIN LATERAL (
                    SELECT occurred_from, occurred_to FROM device_event
                    WHERE device_key = e.device_key AND event_seq < e.event_seq AND occurred_to IS NOT NULL
                    ORDER BY event_seq DESC
                    LIMIT 1) p ON e.occurred_to IS NULL
                WHERE e.rental_id = :rentalId AND e.handling <> 'NOT_OWNED'
                  AND (e.event_type IN ('UNLOCK_RESULT', 'TEMP_UNLOCK') AND e.content ->> 'result' = 'OPEN_CONFIRMED'
                       OR e.event_type = 'UNLOCK_EXEC' AND e.handling = 'APPLIED')
                """)
                .param("rentalId", rentalId)
                .query((rs, row) -> new UnlockRecord(
                        new EventOrder(rs.getInt("device_order"), rs.getLong("event_seq")),
                        rs.getBoolean("is_temporary"),
                        rs.getObject("occurred_to", OffsetDateTime.class),
                        rs.getObject("earliest_known_at", OffsetDateTime.class),
                        rs.getObject("latest_known_at", OffsetDateTime.class)))
                .list();
    }

    public boolean hasSessionEnd(String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM device_event
                               WHERE rental_id = :rentalId AND event_type = 'SESSION_END' AND handling <> 'NOT_OWNED')
                """).param("rentalId", rentalId).query(Boolean.class).single();
    }
}
