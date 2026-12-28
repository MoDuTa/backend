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
    public void lockReportForUpdate(String reportId) {
        jdbc.sql("SELECT report_id FROM report WHERE report_id = :reportId FOR UPDATE")
                .param("reportId", reportId)
                .query(String.class)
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

    @Override
    public List<AdminReportSummaryRow> findAdminReports(
            @Nullable ReportStatus status,
            @Nullable ReportType reportType,
            @Nullable Instant receivedFromInclusive,
            @Nullable Instant receivedToExclusive,
            @Nullable String bikeNo,
            @Nullable Instant longPendingCutoff,
            @Nullable Instant cursorReceivedAt,
            @Nullable String cursorReportId,
            int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT r.report_id,
                       r.report_type,
                       r.sub_type,
                       r.bike_no,
                       r.status,
                       r.final_decision,
                       (r.reply_seq > 0) AS has_reply,
                       r.received_at,
                       r.closed_at
                  FROM report r
                 WHERE r.intake_status = 'CONFIRMED'
                """);
        List<Param> params = new ArrayList<>();
        if (status != null) {
            sql.append(" AND r.status = :status");
            params.add(new Param("status", status.name()));
        }
        if (reportType != null) {
            sql.append(" AND r.report_type = :reportType");
            params.add(new Param("reportType", reportType.name()));
        }
        if (receivedFromInclusive != null) {
            sql.append(" AND r.received_at >= :receivedFrom");
            params.add(new Param("receivedFrom", Timestamp.from(receivedFromInclusive)));
        }
        if (receivedToExclusive != null) {
            sql.append(" AND r.received_at < :receivedTo");
            params.add(new Param("receivedTo", Timestamp.from(receivedToExclusive)));
        }
        if (bikeNo != null) {
            sql.append(" AND r.bike_no = :bikeNo");
            params.add(new Param("bikeNo", bikeNo));
        }
        if (longPendingCutoff != null) {
            sql.append(" AND r.status IN ('RECEIVED', 'IN_PROGRESS')" + " AND r.received_at < :longPendingCutoff");
            params.add(new Param("longPendingCutoff", Timestamp.from(longPendingCutoff)));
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
        return spec.query((rs, rowNum) -> mapAdminSummary(rs)).list();
    }

    @Override
    public Optional<AdminReportDetailRow> findAdminReportDetail(String reportId) {
        return jdbc.sql("""
                SELECT r.report_id,
                       r.report_type,
                       r.sub_type,
                       r.bike_no,
                       r.status,
                       r.final_decision,
                       (r.reply_seq > 0) AS has_reply,
                       r.received_at,
                       r.version,
                       r.reporter_id,
                       r.is_riding_at_report,
                       r.is_loss_in_use,
                       r.content,
                       r.location_lat,
                       r.location_lng,
                       r.locked_station_id,
                       r.rental_id,
                       r.rent_request_id,
                       r.unlock_target,
                       r.intake_result,
                       r.is_theft_hold,
                       r.hold_released_at,
                       r.public_reply,
                       r.replied_at,
                       r.close_reason,
                       r.closed_at,
                       c.center_id AS closure_center_id
                  FROM report r
                  LEFT JOIN closure_event c ON c.closure_event_id = r.closure_event_id
                 WHERE r.report_id = :reportId
                   AND r.intake_status = 'CONFIRMED'
                """)
                .param("reportId", reportId)
                .query((rs, rowNum) -> mapAdminDetail(rs))
                .optional();
    }

    @Override
    public UnprocessedSummaryRow countUnprocessedSummary(Instant longPendingCutoff) {
        return jdbc.sql("""
                SELECT COUNT(*) FILTER (WHERE status = 'RECEIVED') AS received_count,
                       COUNT(*) FILTER (WHERE status = 'IN_PROGRESS') AS in_progress_count,
                       COUNT(*) FILTER (
                           WHERE status IN ('RECEIVED', 'IN_PROGRESS')
                             AND received_at < :longPendingCutoff
                       ) AS long_pending_count
                  FROM report
                 WHERE intake_status = 'CONFIRMED'
                """)
                .param("longPendingCutoff", Timestamp.from(longPendingCutoff))
                .query((rs, rowNum) -> new UnprocessedSummaryRow(
                        rs.getLong("received_count"),
                        rs.getLong("in_progress_count"),
                        rs.getLong("long_pending_count")))
                .single();
    }

    @Override
    public int claimReportForPendingDecision(String reportId, long expectedVersion, boolean markInProgress) {
        return jdbc.sql("""
                UPDATE report
                   SET status = CASE WHEN :markInProgress THEN 'IN_PROGRESS' ELSE status END,
                       version = version + 1
                 WHERE report_id = :reportId
                   AND version = :expectedVersion
                   AND status = 'RECEIVED'
                   AND intake_status = 'CONFIRMED'
                """)
                .param("reportId", reportId)
                .param("expectedVersion", expectedVersion)
                .param("markInProgress", markInProgress)
                .update();
    }

    @Override
    public int revertCorrectionPendingIfUnresolved(String reportId) {
        return jdbc.sql("""
                UPDATE report
                   SET status = 'RECEIVED',
                       version = version + 1
                 WHERE report_id = :reportId
                   AND status = 'IN_PROGRESS'
                   AND final_decision IS NULL
                """).param("reportId", reportId).update();
    }

    @Override
    public Optional<ReportDecisionApplyRow> applyImmediateDecisionIfReceived(
            String reportId,
            long expectedVersion,
            DecisionKind finalDecision,
            ReportStatus nextStatus,
            @Nullable CloseReason closeReason,
            @Nullable Instant closedAt,
            @Nullable String publicReply,
            Instant decidedAt) {
        return jdbc.sql("""
                UPDATE report r
                   SET final_decision = :finalDecision,
                       status = :nextStatus,
                       close_reason = :closeReason,
                       closed_at = :closedAt,
                       public_reply = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN CAST(:publicReply AS varchar)
                           ELSE r.public_reply
                       END,
                       replied_at = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN :decidedAt
                           ELSE r.replied_at
                       END,
                       reply_seq = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN r.reply_seq + 1
                           ELSE r.reply_seq
                       END,
                       version = r.version + 1
                  FROM (SELECT report_id, reply_seq AS prev_reply_seq
                          FROM report
                         WHERE report_id = :reportId) prev
                 WHERE r.report_id = prev.report_id
                   AND r.version = :expectedVersion
                   AND r.status = 'RECEIVED'
                   AND r.intake_status = 'CONFIRMED'
                RETURNING r.status,
                          r.version,
                          r.public_reply,
                          r.replied_at,
                          r.reply_seq,
                          (r.reply_seq > prev.prev_reply_seq) AS reply_changed
                """)
                .param("reportId", reportId)
                .param("expectedVersion", expectedVersion)
                .param("finalDecision", finalDecision.name())
                .param("nextStatus", nextStatus.name())
                .param("closeReason", closeReason == null ? null : closeReason.name(), java.sql.Types.VARCHAR)
                .param("closedAt", closedAt == null ? null : Timestamp.from(closedAt), java.sql.Types.TIMESTAMP)
                .param("publicReply", publicReply, java.sql.Types.VARCHAR)
                .param("decidedAt", Timestamp.from(decidedAt))
                .query((rs, rowNum) -> mapDecisionApplyRow(rs))
                .optional();
    }

    @Override
    public Optional<ReportDecisionApplyRow> applyAcceptedRentalDecision(
            String reportId,
            DecisionKind finalDecision,
            boolean releaseTheftHold,
            @Nullable String publicReply,
            Instant decisionDecidedAt,
            Instant decidedAt) {
        return jdbc.sql("""
                UPDATE report r
                   SET final_decision = :finalDecision,
                       status = 'CLOSED',
                       close_reason = 'ADMIN',
                       closed_at = :decidedAt,
                       hold_released_at = CASE
                           WHEN :releaseTheftHold AND r.is_theft_hold AND r.hold_released_at IS NULL
                           THEN :decidedAt
                           ELSE r.hold_released_at
                       END,
                       public_reply = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND (r.replied_at IS NULL OR r.replied_at < :decisionDecidedAt)
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN CAST(:publicReply AS varchar)
                           ELSE r.public_reply
                       END,
                       replied_at = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND (r.replied_at IS NULL OR r.replied_at < :decisionDecidedAt)
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN :decidedAt
                           ELSE r.replied_at
                       END,
                       reply_seq = CASE
                           WHEN CAST(:publicReply AS varchar) IS NOT NULL
                                AND (r.replied_at IS NULL OR r.replied_at < :decisionDecidedAt)
                                AND r.public_reply IS DISTINCT FROM CAST(:publicReply AS varchar)
                           THEN r.reply_seq + 1
                           ELSE r.reply_seq
                       END,
                       version = r.version + 1
                  FROM (SELECT report_id, reply_seq AS prev_reply_seq
                          FROM report
                         WHERE report_id = :reportId) prev
                 WHERE r.report_id = prev.report_id
                   AND r.status IN ('RECEIVED', 'IN_PROGRESS')
                   AND r.intake_status = 'CONFIRMED'
                RETURNING r.status,
                          r.version,
                          r.public_reply,
                          r.replied_at,
                          r.reply_seq,
                          (r.reply_seq > prev.prev_reply_seq) AS reply_changed
                """)
                .param("reportId", reportId)
                .param("finalDecision", finalDecision.name())
                .param("releaseTheftHold", releaseTheftHold)
                .param("publicReply", publicReply, java.sql.Types.VARCHAR)
                .param("decisionDecidedAt", Timestamp.from(decisionDecidedAt))
                .param("decidedAt", Timestamp.from(decidedAt))
                .query((rs, rowNum) -> mapDecisionApplyRow(rs))
                .optional();
    }

    @Override
    public Optional<ReplyUpdateRow> updateReplyIfVersionMatches(
            String reportId, long expectedVersion, String publicReply, Instant repliedAt, boolean openOnly) {
        StringBuilder sql = new StringBuilder("""
                UPDATE report
                   SET public_reply = :publicReply,
                       replied_at = :repliedAt,
                       reply_seq = reply_seq + 1,
                       version = version + 1
                 WHERE report_id = :reportId
                   AND version = :expectedVersion
                   AND intake_status = 'CONFIRMED'
                   AND public_reply IS DISTINCT FROM :publicReply
                """);
        if (openOnly) {
            sql.append(" AND status IN ('RECEIVED', 'IN_PROGRESS')");
        }
        sql.append(" RETURNING status, version, public_reply, replied_at, reply_seq");
        return jdbc.sql(sql.toString())
                .param("reportId", reportId)
                .param("expectedVersion", expectedVersion)
                .param("publicReply", publicReply)
                .param("repliedAt", Timestamp.from(repliedAt))
                .query((rs, rowNum) -> new ReplyUpdateRow(
                        ReportStatus.valueOf(rs.getString("status")),
                        rs.getLong("version"),
                        rs.getString("public_reply"),
                        rs.getTimestamp("replied_at").toInstant(),
                        rs.getInt("reply_seq")))
                .optional();
    }

    @Override
    public List<RecoveryTargetRow> findRecoveryTargets(@Nullable String cursorReportId, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT r.report_id,
                       r.bike_no,
                       r.report_type,
                       r.sub_type,
                       r.content,
                       r.received_at
                  FROM report r
                 WHERE r.intake_status = 'CONFIRMED'
                   AND r.status = 'IN_PROGRESS'
                   AND r.final_decision = 'RECOVERY_NEEDED'
                   AND r.bike_no IS NOT NULL
                """);
        if (cursorReportId != null) {
            sql.append(" AND r.report_id > :cursorReportId");
        }
        sql.append(" ORDER BY r.report_id ASC LIMIT :limit");

        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString());
        if (cursorReportId != null) {
            spec = spec.param("cursorReportId", cursorReportId);
        }
        return spec.param("limit", limit)
                .query((rs, rowNum) -> new RecoveryTargetRow(
                        rs.getString("report_id"),
                        rs.getString("bike_no"),
                        ReportType.valueOf(rs.getString("report_type")),
                        parseEnum(rs.getString("sub_type"), ReportSubType.class),
                        rs.getString("content"),
                        rs.getTimestamp("received_at").toInstant()))
                .list();
    }

    @Override
    public List<ClosedReportRow> closeOpenReportsByEvent(
            String bikeNo,
            List<ReportType> targetTypes,
            Instant basisAt,
            boolean inclusiveBasisAt,
            CloseReason closeReason,
            long closureEventId) {
        String op = inclusiveBasisAt ? "<=" : "<";
        List<String> typeNames = targetTypes.stream().map(Enum::name).toList();
        return jdbc.sql("""
                UPDATE report
                   SET status = 'CLOSED',
                       close_reason = :closeReason,
                       closed_at = :basisAt,
                       closure_event_id = :closureEventId,
                       version = version + 1
                 WHERE bike_no = :bikeNo
                   AND report_type IN (:targetTypes)
                   AND status IN ('RECEIVED', 'IN_PROGRESS')
                   AND intake_status = 'CONFIRMED'
                   AND received_at %s :basisAt
                RETURNING report_id, reporter_id, report_type, bike_no
                """.formatted(op))
                .param("closeReason", closeReason.name())
                .param("basisAt", Timestamp.from(basisAt))
                .param("closureEventId", closureEventId)
                .param("bikeNo", bikeNo)
                .param("targetTypes", typeNames)
                .query((rs, rowNum) -> new ClosedReportRow(
                        rs.getString("report_id"),
                        rs.getString("reporter_id"),
                        ReportType.valueOf(rs.getString("report_type")),
                        rs.getString("bike_no")))
                .list();
    }

    @Override
    public List<TheftHoldRealertCandidateRow> findTheftHoldRealertCandidates(Instant cutoff24h) {
        return jdbc.sql("""
                SELECT r.report_id, r.received_at
                  FROM report r
                 WHERE r.is_theft_hold = true
                   AND r.hold_released_at IS NULL
                   AND r.status IN ('RECEIVED', 'IN_PROGRESS')
                   AND r.intake_status = 'CONFIRMED'
                   AND r.received_at < :cutoff24h
                   AND NOT EXISTS (
                       SELECT 1
                         FROM report_notice n
                        WHERE n.report_id = r.report_id
                          AND n.notice_type = 'THEFT_HOLD_REALERT'
                   )
                 ORDER BY r.received_at ASC
                """)
                .param("cutoff24h", Timestamp.from(cutoff24h))
                .query((rs, rowNum) -> new TheftHoldRealertCandidateRow(
                        rs.getString("report_id"),
                        rs.getTimestamp("received_at").toInstant()))
                .list();
    }

    @Override
    public List<String> findPendingIntakeReportIdsOlderThan(Instant cutoff10m) {
        return jdbc.sql("""
                SELECT report_id
                  FROM report
                 WHERE intake_status = 'PENDING'
                   AND received_at <= :cutoff10m
                 ORDER BY received_at ASC
                """)
                .param("cutoff10m", Timestamp.from(cutoff10m))
                .query(String.class)
                .list();
    }

    @Override
    public CleanupCountsRow countCleanupCounts() {
        return jdbc.sql("""
                SELECT (SELECT COUNT(*)
                          FROM report
                         WHERE status IN ('RECEIVED', 'IN_PROGRESS')
                           AND intake_status = 'CONFIRMED') AS open_report_count,
                       (SELECT COUNT(*)
                          FROM report
                         WHERE intake_status = 'PENDING') AS pending_intake_count
                """).query((rs, rowNum) -> mapCleanupCounts(rs)).single();
    }

    private static CleanupCountsRow mapCleanupCounts(ResultSet rs) throws SQLException {
        return new CleanupCountsRow(rs.getLong("open_report_count"), rs.getLong("pending_intake_count"));
    }

    private static AdminReportSummaryRow mapAdminSummary(ResultSet rs) throws SQLException {
        Timestamp closedAt = rs.getTimestamp("closed_at");
        return new AdminReportSummaryRow(
                rs.getString("report_id"),
                ReportType.valueOf(rs.getString("report_type")),
                parseEnum(rs.getString("sub_type"), ReportSubType.class),
                rs.getString("bike_no"),
                ReportStatus.valueOf(rs.getString("status")),
                parseEnum(rs.getString("final_decision"), DecisionKind.class),
                rs.getBoolean("has_reply"),
                rs.getTimestamp("received_at").toInstant(),
                closedAt == null ? null : closedAt.toInstant());
    }

    private static AdminReportDetailRow mapAdminDetail(ResultSet rs) throws SQLException {
        Timestamp holdReleasedAt = rs.getTimestamp("hold_released_at");
        Timestamp repliedAt = rs.getTimestamp("replied_at");
        Timestamp closedAt = rs.getTimestamp("closed_at");
        return new AdminReportDetailRow(
                rs.getString("report_id"),
                ReportType.valueOf(rs.getString("report_type")),
                parseEnum(rs.getString("sub_type"), ReportSubType.class),
                rs.getString("bike_no"),
                ReportStatus.valueOf(rs.getString("status")),
                parseEnum(rs.getString("final_decision"), DecisionKind.class),
                rs.getBoolean("has_reply"),
                rs.getTimestamp("received_at").toInstant(),
                rs.getLong("version"),
                rs.getString("reporter_id"),
                rs.getBoolean("is_riding_at_report"),
                rs.getBoolean("is_loss_in_use"),
                rs.getString("content"),
                rs.getBigDecimal("location_lat"),
                rs.getBigDecimal("location_lng"),
                rs.getString("locked_station_id"),
                rs.getString("rental_id"),
                rs.getString("rent_request_id"),
                parseEnum(rs.getString("unlock_target"), UnlockTarget.class),
                rs.getString("intake_result"),
                rs.getBoolean("is_theft_hold"),
                holdReleasedAt == null ? null : holdReleasedAt.toInstant(),
                rs.getString("public_reply"),
                repliedAt == null ? null : repliedAt.toInstant(),
                parseEnum(rs.getString("close_reason"), CloseReason.class),
                closedAt == null ? null : closedAt.toInstant(),
                rs.getString("closure_center_id"));
    }

    private static ReportDecisionApplyRow mapDecisionApplyRow(ResultSet rs) throws SQLException {
        Timestamp repliedAt = rs.getTimestamp("replied_at");
        return new ReportDecisionApplyRow(
                ReportStatus.valueOf(rs.getString("status")),
                rs.getLong("version"),
                rs.getString("public_reply"),
                repliedAt == null ? null : repliedAt.toInstant(),
                rs.getInt("reply_seq"),
                rs.getBoolean("reply_changed"));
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
