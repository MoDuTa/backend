package com.moduta.prediction.domain.export;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** AI팀 자료 내보내기 기록(ERD 3.21). */
@Repository
@RequiredArgsConstructor
public class ExportRunRepository {

    private final JdbcClient jdbc;

    /** 자료와 날짜를 잡는다. 0이면 다른 pod가 이미 잡았거나 끝냈다. */
    public int insertIfAbsent(ExportType type, LocalDate targetDate, OffsetDateTime startedAt) {
        return jdbc.sql("""
                INSERT INTO export_run (export_type, target_date, started_at) VALUES (:type, :targetDate, :startedAt)
                ON CONFLICT (export_type, target_date) DO NOTHING
                """)
                .param("type", type.name())
                .param("targetDate", targetDate)
                .param("startedAt", startedAt)
                .update();
    }

    /** 실패한 날짜를 다시 만들려고 잡는다. */
    public int restartIfFailed(ExportType type, LocalDate targetDate, OffsetDateTime startedAt) {
        return jdbc.sql("""
                UPDATE export_run
                SET status = 'RUNNING', started_at = :startedAt, finished_at = NULL, attempt_count = attempt_count + 1
                WHERE export_type = :type AND target_date = :targetDate AND status = 'FAILED'
                """)
                .param("startedAt", startedAt)
                .param("type", type.name())
                .param("targetDate", targetDate)
                .update();
    }

    /** 진행 중인 채 남은 지난 날짜. 이른 것부터 */
    public List<LocalDate> findRunningBefore(ExportType type, LocalDate targetDate) {
        return jdbc.sql("""
                SELECT target_date FROM export_run
                WHERE export_type = :type AND target_date < :targetDate AND status = 'RUNNING'
                ORDER BY target_date
                """)
                .param("type", type.name())
                .param("targetDate", targetDate)
                .query(LocalDate.class)
                .list();
    }

    /** 실패했거나 기록이 없는 날짜. {@code from}은 포함하고 {@code until}은 뺀다. 이른 것부터 */
    public List<LocalDate> findFailedOrMissing(ExportType type, LocalDate from, LocalDate until) {
        return jdbc.sql("""
                SELECT d.target_date
                FROM (SELECT CAST(:from AS date) + i AS target_date
                      FROM generate_series(0, CAST(:until AS date) - CAST(:from AS date) - 1) AS i) d
                LEFT JOIN export_run r ON r.export_type = :type AND r.target_date = d.target_date
                WHERE r.target_date IS NULL OR r.status = 'FAILED'
                ORDER BY d.target_date
                """)
                .param("type", type.name())
                .param("from", from)
                .param("until", until)
                .query(LocalDate.class)
                .list();
    }

    /** 결과를 남긴다. 0이면 이미 끝난 것으로 닫혔다. */
    public int finishIfRunning(
            ExportType type, LocalDate targetDate, ExportOutcome outcome, OffsetDateTime finishedAt) {
        return jdbc.sql("""
                UPDATE export_run
                SET status = :status, finished_at = :finishedAt, row_count = :rowCount, object_key = :objectKey
                WHERE export_type = :type AND target_date = :targetDate AND status = 'RUNNING'
                """)
                .param("status", outcome.status().name())
                .param("finishedAt", finishedAt)
                .param("rowCount", outcome.rowCount())
                .param("objectKey", outcome.objectKey())
                .param("type", type.name())
                .param("targetDate", targetDate)
                .update();
    }

    /** 실패했거나 끝나지 않았는지. 실행하지 않은 날짜는 해당하지 않는다. */
    public boolean isUnsuccessful(ExportType type, LocalDate targetDate) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM export_run
                               WHERE export_type = :type AND target_date = :targetDate
                                 AND status IN ('FAILED', 'RUNNING'))
                """)
                .param("type", type.name())
                .param("targetDate", targetDate)
                .query(Boolean.class)
                .single();
    }

    /** 마지막으로 파일을 올린 실행이 시작한 시각 */
    public Optional<OffsetDateTime> findLastUploadStartedAt(ExportType type) {
        return jdbc.sql("""
                SELECT started_at FROM export_run WHERE export_type = :type AND status = 'SUCCEEDED'
                ORDER BY target_date DESC LIMIT 1
                """)
                .param("type", type.name())
                .query(OffsetDateTime.class)
                .optional();
    }

    public int deleteBefore(LocalDate date) {
        return jdbc.sql("DELETE FROM export_run WHERE target_date < :date")
                .param("date", date)
                .update();
    }
}
