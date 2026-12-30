package com.moduta.rental.regional.domain.device;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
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

    /** {@code seqs} 가운데 이미 저장한 순번 */
    public Set<Long> findSavedSeqs(DeviceKey key, Collection<Long> seqs) {
        return jdbc.sql("""
                SELECT event_seq FROM device_event WHERE device_key = :key AND event_seq = ANY(:seqs)
                """)
                .param("key", key.bytes())
                .param("seqs", seqs.toArray(Long[]::new))
                .query(Long.class)
                .set();
    }
}
