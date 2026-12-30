package com.moduta.rental.regional.domain.device;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 단말 사건 원문(ERD 3.18). 같은 단말의 같은 순번은 한 번만 저장한다. */
@Repository
@RequiredArgsConstructor
public class DeviceEventRepository {

    private final JdbcClient jdbc;

    /**
     * 단말이 LTE로 직접 보낸 사건을 저장한다.
     *
     * @param occurred 계산한 사건 시각. 그 부팅의 기준점이 없으면 비어 있다
     * @return 0이면 이미 저장한 사건이다
     */
    public int insertIfAbsent(
            DeviceKey key,
            String bikeNo,
            DeviceEvent event,
            Optional<TimeRange> occurred,
            ReceivedVia via,
            EventHandling handling,
            OffsetDateTime receivedAt) {
        return jdbc.sql("""
                INSERT INTO device_event
                    (device_key, event_seq, bike_no, event_type, rental_id, request_id, boot_no, elapsed_ms,
                     occurred_from, occurred_to, content, received_via, received_at, handling)
                VALUES (:key, :eventSeq, :bikeNo, :eventType, :rentalId, :requestId, :bootNo, :elapsedMs,
                        :occurredFrom, :occurredTo, CAST(:content AS jsonb), :via, :receivedAt, :handling)
                ON CONFLICT (device_key, event_seq) DO NOTHING
                """)
                .param("key", key.bytes())
                .param("eventSeq", event.eventSeq())
                .param("bikeNo", bikeNo)
                .param("eventType", event.type().name())
                .param("rentalId", event.rentalId())
                .param("requestId", event.requestId())
                .param("bootNo", event.time().bootNo())
                .param("elapsedMs", event.time().elapsedMs())
                .param("occurredFrom", occurred.map(TimeRange::from).orElse(null))
                .param("occurredTo", occurred.map(TimeRange::to).orElse(null))
                .param("content", event.content())
                .param("via", via.name())
                .param("receivedAt", receivedAt)
                .param("handling", handling.name())
                .update();
    }

    /** 해제 실행만으로 대여를 확정했을 때 그 해제 실행을 반영한 기록으로 바꾼다. 관리자 보정이 풀린 기록으로 본다(ERD 3.18). */
    public void applyRentUnlockExec(String rentalId) {
        jdbc.sql("""
                UPDATE device_event SET handling = 'APPLIED'
                WHERE rental_id = :rentalId AND event_type = 'UNLOCK_EXEC' AND handling = 'RECORDED'
                  AND content ->> 'purpose' = 'RENT'
                """).param("rentalId", rentalId).update();
    }

    /** 대여를 열 때의 해제 결과를 저장했는지 */
    public boolean hasRentUnlockResult(String rentalId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM device_event
                               WHERE rental_id = :rentalId AND event_type = 'UNLOCK_RESULT' AND handling <> 'NOT_OWNED'
                                 AND content ->> 'purpose' = 'RENT')
                """).param("rentalId", rentalId).query(Boolean.class).single();
    }

    /**
     * 재부팅 뒤 기준점이 없는 사건의 시각을 추정할 값. 같은 단말의 앞선 사건 가운데 시각을 아는 마지막 사건의 이른 쪽이다(R-RNT-06).
     */
    public Optional<OffsetDateTime> findLastKnownTimeBefore(EventRef event) {
        return jdbc.sql("""
                SELECT occurred_from FROM device_event
                WHERE device_key = :key AND event_seq < :eventSeq AND occurred_from IS NOT NULL
                ORDER BY event_seq DESC
                LIMIT 1
                """)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .query(OffsetDateTime.class)
                .optional();
    }

    /** 단말이 이 요청의 해제를 실행했다는 기록을 받았는지. 결과가 센서 오류여도 같다 */
    public boolean hasExecuted(String requestId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM device_event
                               WHERE request_id = :requestId AND event_type IN ('UNLOCK_EXEC', 'UNLOCK_RESULT')
                                 AND handling <> 'NOT_OWNED')
                """).param("requestId", requestId).query(Boolean.class).single();
    }

    /** 기록만 한 사건을 판정에 쓴 사건으로 바꾼다. 그 뒤에는 시각을 다시 계산하지 않는다. */
    public void markApplied(EventRef event) {
        jdbc.sql("""
                UPDATE device_event SET handling = 'APPLIED'
                WHERE device_key = :key AND event_seq = :eventSeq AND handling = 'RECORDED'
                """)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .update();
    }

    /** 저장해 둔 임시잠금 해제 실행. 결과까지 저장했으면 그 결과로 판정했으므로 비어 있다. */
    public Optional<RideEvent> findTempUnlockExecution(String unlockRequestId) {
        return jdbc.sql("""
                SELECT encode(e.device_key, 'base64') AS device_key, e.event_seq, e.bike_no, e.rental_id,
                       e.occurred_from, e.occurred_to, e.received_at
                FROM device_event e
                WHERE e.request_id = :requestId AND e.event_type = 'UNLOCK_EXEC' AND e.handling = 'RECORDED'
                  AND NOT EXISTS (SELECT 1 FROM device_event r
                                  WHERE r.request_id = :requestId AND r.event_type = 'UNLOCK_RESULT'
                                    AND r.handling <> 'NOT_OWNED')
                """)
                .param("requestId", unlockRequestId)
                .query((rs, row) -> {
                    @Nullable OffsetDateTime from = rs.getObject("occurred_from", OffsetDateTime.class);
                    return new RideEvent(
                            new EventRef(DeviceKey.of(rs.getString("device_key")), rs.getLong("event_seq")),
                            rs.getString("bike_no"),
                            rs.getString("rental_id"),
                            from == null
                                    ? null
                                    : new TimeRange(from, rs.getObject("occurred_to", OffsetDateTime.class)),
                            rs.getObject("received_at", OffsetDateTime.class));
                })
                .optional();
    }

    /** {@code seqs} 가운데 이미 처리한 순번. 사건은 90일 뒤 지우지만 반납 판정은 더 오래 남으므로 함께 본다. */
    public Set<Long> findSavedSeqs(DeviceKey key, Collection<Long> seqs) {
        return jdbc.sql("""
                SELECT event_seq FROM device_event WHERE device_key = :key AND event_seq = ANY(:seqs)
                UNION
                SELECT event_seq FROM lock_judgement WHERE device_key = :key AND event_seq = ANY(:seqs)
                """)
                .param("key", key.bytes())
                .param("seqs", seqs.toArray(Long[]::new))
                .query(Long.class)
                .set();
    }
}
