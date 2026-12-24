package com.moduta.report.domain.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-01·04 ReportRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class ReportRepositoryCustomImpl implements ReportRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void acquireBikeLock(String bikeNo) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:bikeNo))")
                .param("bikeNo", bikeNo)
                .query(Object.class)
                .optional();
    }

    @Override
    public int confirmIntakeIfPending(
            String reportId,
            @Nullable String intakeResult,
            @Nullable String resolvedBikeNo,
            boolean ridingAtReport,
            boolean theftHold,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report
                   SET intake_status = 'CONFIRMED',
                       intake_result = :intakeResult,
                       intake_resolved_at = :resolvedAt,
                       bike_no = COALESCE(:resolvedBikeNo, bike_no),
                       is_riding_at_report = CASE
                           WHEN report_type = 'USAGE_RETURN' THEN :ridingAtReport
                           ELSE is_riding_at_report
                       END,
                       is_theft_hold = CASE
                           WHEN report_type = 'USAGE_RETURN' THEN :theftHold
                           ELSE false
                       END
                 WHERE report_id = :reportId
                   AND intake_status = 'PENDING'
                """)
                .param("reportId", reportId)
                .param("intakeResult", intakeResult)
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .param("resolvedBikeNo", resolvedBikeNo)
                .param("ridingAtReport", ridingAtReport)
                .param("theftHold", theftHold)
                .update();
    }

    @Override
    public Optional<Boolean> rejectIntakeIfPending(
            String reportId,
            @Nullable String intakeResult,
            String rejectCode,
            @Nullable String resolvedBikeNo,
            CloseReason closeReason,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report
                   SET intake_status = 'REJECTED',
                       intake_result = :intakeResult,
                       intake_reject_code = :rejectCode,
                       bike_no = COALESCE(:resolvedBikeNo, bike_no),
                       intake_resolved_at = :resolvedAt,
                       status = 'CLOSED',
                       close_reason = :closeReason,
                       closed_at = :resolvedAt
                 WHERE report_id = :reportId
                   AND intake_status = 'PENDING'
                RETURNING is_pending_guided
                """)
                .param("reportId", reportId)
                .param("intakeResult", intakeResult)
                .param("rejectCode", rejectCode)
                .param("resolvedBikeNo", resolvedBikeNo)
                .param("closeReason", closeReason.name())
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .query(Boolean.class)
                .optional();
    }

    @Override
    public int markPendingGuidedIfPending(String reportId) {
        return jdbc.sql("""
                UPDATE report
                   SET is_pending_guided = true
                 WHERE report_id = :reportId
                   AND intake_status = 'PENDING'
                """).param("reportId", reportId).update();
    }

    @Override
    public List<MyReportSummaryRow> findMyReports(
            String reporterId,
            @Nullable ReportStatus status,
            @Nullable ReportType reportType,
            @Nullable Instant cursorReceivedAt,
            @Nullable String cursorReportId,
            int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT r.report_id,
                       r.report_type,
                       r.sub_type,
                       r.bike_no,
                       r.status,
                       r.intake_status,
                       (r.status = 'IN_PROGRESS' AND EXISTS (
                           SELECT 1
                             FROM report_decision d
                            WHERE d.report_id = r.report_id
                              AND d.decision = 'CORRECTION'
                              AND d.status = 'PENDING'
                       )) AS is_correction_pending,
                       r.close_reason,
                       (r.reply_seq > 0) AS has_reply,
                       r.received_at
                  FROM report r
                 WHERE r.reporter_id = :reporterId
                   AND (r.intake_status IN ('CONFIRMED', 'PENDING')
                        OR r.close_reason = 'UNREGISTERED_BIKE')
                """);
        List<Param> params = new ArrayList<>();
        params.add(new Param("reporterId", reporterId));
        if (status != null) {
            sql.append(" AND r.status = :status");
            params.add(new Param("status", status.name()));
        }
        if (reportType != null) {
            sql.append(" AND r.report_type = :reportType");
            params.add(new Param("reportType", reportType.name()));
        }
        if (cursorReceivedAt != null && cursorReportId != null) {
            sql.append(" AND (r.received_at < :cursorReceivedAt"
                    + " OR (r.received_at = :cursorReceivedAt AND r.report_id < :cursorReportId))");
            params.add(new Param("cursorReceivedAt", Timestamp.from(cursorReceivedAt)));
            params.add(new Param("cursorReportId", cursorReportId));
        }
        sql.append(" ORDER BY r.received_at DESC, r.report_id DESC LIMIT :limit");
        params.add(new Param("limit", limit));

        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString());
        for (Param param : params) {
            spec = spec.param(param.name(), param.value());
        }
        return spec.query((rs, rowNum) -> mapSummary(rs)).list();
    }

    @Override
    public Optional<MyReportDetailRow> findMyReportDetail(String reporterId, String reportId) {
        return jdbc.sql("""
                SELECT r.report_id,
                       r.report_type,
                       r.sub_type,
                       r.bike_no,
                       r.status,
                       r.intake_status,
                       (r.status = 'IN_PROGRESS' AND EXISTS (
                           SELECT 1
                             FROM report_decision d
                            WHERE d.report_id = r.report_id
                              AND d.decision = 'CORRECTION'
                              AND d.status = 'PENDING'
                       )) AS is_correction_pending,
                       r.close_reason,
                       (r.reply_seq > 0) AS has_reply,
                       r.received_at,
                       r.content,
                       r.location_lat,
                       r.location_lng,
                       r.rental_id,
                       r.public_reply,
                       r.replied_at
                  FROM report r
                 WHERE r.reporter_id = :reporterId
                   AND r.report_id = :reportId
                   AND (r.intake_status IN ('CONFIRMED', 'PENDING')
                        OR r.close_reason = 'UNREGISTERED_BIKE')
                """)
                .param("reporterId", reporterId)
                .param("reportId", reportId)
                .query((rs, rowNum) -> mapDetail(rs))
                .optional();
    }

    private static MyReportSummaryRow mapSummary(ResultSet rs) throws SQLException {
        return new MyReportSummaryRow(
                rs.getString("report_id"),
                ReportType.valueOf(rs.getString("report_type")),
                parseEnum(rs.getString("sub_type"), ReportSubType.class),
                rs.getString("bike_no"),
                ReportStatus.valueOf(rs.getString("status")),
                IntakeStatus.valueOf(rs.getString("intake_status")),
                rs.getBoolean("is_correction_pending"),
                parseEnum(rs.getString("close_reason"), CloseReason.class),
                rs.getBoolean("has_reply"),
                rs.getTimestamp("received_at").toInstant());
    }

    private static MyReportDetailRow mapDetail(ResultSet rs) throws SQLException {
        Timestamp repliedAt = rs.getTimestamp("replied_at");
        return new MyReportDetailRow(
                rs.getString("report_id"),
                ReportType.valueOf(rs.getString("report_type")),
                parseEnum(rs.getString("sub_type"), ReportSubType.class),
                rs.getString("bike_no"),
                ReportStatus.valueOf(rs.getString("status")),
                IntakeStatus.valueOf(rs.getString("intake_status")),
                rs.getBoolean("is_correction_pending"),
                parseEnum(rs.getString("close_reason"), CloseReason.class),
                rs.getBoolean("has_reply"),
                rs.getTimestamp("received_at").toInstant(),
                rs.getString("content"),
                rs.getBigDecimal("location_lat"),
                rs.getBigDecimal("location_lng"),
                rs.getString("rental_id"),
                rs.getString("public_reply"),
                repliedAt == null ? null : repliedAt.toInstant());
    }

    private static <E extends Enum<E>> @Nullable E parseEnum(@Nullable String value, Class<E> type) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    private record Param(String name, Object value) {}
}
