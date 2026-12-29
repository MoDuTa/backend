package com.moduta.prediction.domain.copy;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 사본 대조 기록(ERD 3.3). */
@Repository
@RequiredArgsConstructor
public class CopySyncRunRepository {

    private final JdbcClient jdbc;

    /**
     * 그날의 다음 시도를 맡는다. 끝낸 대조가 있거나, 시작한 지 {@code retryAfter}가 지나지 않은 시도가 있으면 비어 있다.
     *
     * <p>날짜가 바뀌는 때에 전날의 시도가 아직 돌고 있을 수 있어, 끝나지 않은 시도는 날짜와 관계없이 본다.
     *
     * <p>대여소를 모두 맞췄어도 tenant가 응답하지 않아 지자체 사본이 아직 없으면 끝낸 것으로 보지 않는다(F-PRD-07 E4).
     */
    public Optional<CopySyncAttempt> claimNext(LocalDate syncDate, OffsetDateTime now, Duration retryAfter) {
        return jdbc.sql("""
                INSERT INTO copy_sync_run (sync_date, attempt_no, started_at)
                SELECT :syncDate, COALESCE(max(attempt_no), 0) + 1, :now
                FROM copy_sync_run WHERE sync_date = :syncDate
                HAVING count(*) FILTER (
                    WHERE started_at > :retryBefore
                       OR (result = 'SUCCEEDED'
                           AND (tenant_result <> 'NO_RESPONSE' OR EXISTS (SELECT 1 FROM tenant_snapshot)))) = 0
                   AND NOT EXISTS (SELECT 1 FROM copy_sync_run
                                   WHERE finished_at IS NULL AND started_at > :retryBefore)
                ON CONFLICT (sync_date, attempt_no) DO NOTHING
                RETURNING attempt_no
                """)
                .param("syncDate", syncDate)
                .param("now", now)
                .param("retryBefore", now.minus(retryAfter))
                .query(Integer.class)
                .optional()
                .map(attemptNo -> new CopySyncAttempt(syncDate, attemptNo));
    }

    /** 대조하던 pod가 꺼져 {@code retryAfter}가 지나도록 끝나지 않은 시도를 실패로 닫는다(E3). */
    public int closeAbandoned(OffsetDateTime now, Duration retryAfter) {
        return jdbc.sql("""
                UPDATE copy_sync_run SET result = 'FAILED', finished_at = :now
                WHERE finished_at IS NULL AND started_at <= :retryBefore
                """)
                .param("now", now)
                .param("retryBefore", now.minus(retryAfter))
                .update();
    }

    /** 0이면 그사이 실패로 닫힌 시도다. */
    public int finishIfRunning(
            CopySyncAttempt attempt,
            boolean isStationSynced,
            int fixedStationCount,
            TenantSyncResult tenantResult,
            OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE copy_sync_run
                SET result = :result, finished_at = :now, fixed_station_count = :fixedStationCount,
                    tenant_result = :tenantResult
                WHERE sync_date = :syncDate AND attempt_no = :attemptNo AND finished_at IS NULL
                """)
                .param("result", isStationSynced ? "SUCCEEDED" : "FAILED")
                .param("now", now)
                .param("fixedStationCount", fixedStationCount)
                .param("tenantResult", tenantResult.name())
                .param("syncDate", attempt.syncDate())
                .param("attemptNo", attempt.attemptNo())
                .update();
    }

    public int deleteBefore(LocalDate date) {
        return jdbc.sql("DELETE FROM copy_sync_run WHERE sync_date < :date")
                .param("date", date)
                .update();
    }
}
