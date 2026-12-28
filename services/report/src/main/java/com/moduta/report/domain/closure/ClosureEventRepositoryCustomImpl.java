package com.moduta.report.domain.closure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-07 ClosureEventRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class ClosureEventRepositoryCustomImpl implements ClosureEventRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public Optional<Long> insertIntakeDoneIfAbsent(
            String bikeNo, Instant completedAt, String intakeId, String centerId, UUID sourceEventId) {
        return jdbc.sql("""
                INSERT INTO closure_event (cause, bike_no, basis_at, intake_id, center_id, source_event_id, closed_count)
                VALUES ('INTAKE_DONE', :bikeNo, :basisAt, :intakeId, :centerId, :sourceEventId, 0)
                ON CONFLICT (intake_id) WHERE intake_id IS NOT NULL DO NOTHING
                RETURNING closure_event_id
                """)
                .param("bikeNo", bikeNo)
                .param("basisAt", Timestamp.from(completedAt))
                .param("intakeId", intakeId)
                .param("centerId", centerId)
                .param("sourceEventId", sourceEventId)
                .query(Long.class)
                .optional();
    }

    @Override
    public Optional<Long> insertLongUnrecoveredIfAbsent(
            String bikeNo, Instant changedAt, long changeSeq, UUID sourceEventId) {
        return jdbc.sql("""
                INSERT INTO closure_event (cause, bike_no, basis_at, change_seq, source_event_id, closed_count)
                VALUES ('LONG_UNRECOVERED', :bikeNo, :basisAt, :changeSeq, :sourceEventId, 0)
                ON CONFLICT (bike_no, change_seq) WHERE change_seq IS NOT NULL DO NOTHING
                RETURNING closure_event_id
                """)
                .param("bikeNo", bikeNo)
                .param("basisAt", Timestamp.from(changedAt))
                .param("changeSeq", changeSeq)
                .param("sourceEventId", sourceEventId)
                .query(Long.class)
                .optional();
    }

    @Override
    public Optional<Long> insertBreakdownClearedIfAbsent(String bikeNo, Instant submittedAt, UUID sourceEventId) {
        return jdbc.sql("""
                INSERT INTO closure_event (cause, bike_no, basis_at, source_event_id, closed_count)
                VALUES ('BREAKDOWN_CLEARED', :bikeNo, :basisAt, :sourceEventId, 0)
                ON CONFLICT (bike_no, basis_at) WHERE cause = 'BREAKDOWN_CLEARED' DO NOTHING
                RETURNING closure_event_id
                """)
                .param("bikeNo", bikeNo)
                .param("basisAt", Timestamp.from(submittedAt))
                .param("sourceEventId", sourceEventId)
                .query(Long.class)
                .optional();
    }

    @Override
    public void updateClosedCount(long closureEventId, int closedCount) {
        jdbc.sql("""
                UPDATE closure_event
                   SET closed_count = :closedCount
                 WHERE closure_event_id = :closureEventId
                """)
                .param("closedCount", closedCount)
                .param("closureEventId", closureEventId)
                .update();
    }

    @Override
    public void incrementClosedCount(long closureEventId) {
        jdbc.sql("""
                UPDATE closure_event
                   SET closed_count = closed_count + 1
                 WHERE closure_event_id = :closureEventId
                """).param("closureEventId", closureEventId).update();
    }
}
