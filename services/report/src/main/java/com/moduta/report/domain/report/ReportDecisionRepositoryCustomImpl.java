package com.moduta.report.domain.report;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-03 ReportDecisionRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class ReportDecisionRepositoryCustomImpl implements ReportDecisionRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int acceptDecisionIfPending(
            String decisionId,
            String rentalResult,
            @Nullable String resultDetail,
            ReportStatus statusAfter,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET status = 'ACCEPTED',
                       rental_result = :rentalResult,
                       result_detail = CAST(:resultDetail AS jsonb),
                       status_after = :statusAfter,
                       resolved_at = :resolvedAt
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """)
                .param("decisionId", decisionId)
                .param("rentalResult", rentalResult)
                .param("resultDetail", resultDetail)
                .param("statusAfter", statusAfter.name())
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .update();
    }

    @Override
    public int rejectDecisionIfPending(
            String decisionId,
            @Nullable String rentalResult,
            String rejectCode,
            @Nullable String resultDetail,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET status = 'REJECTED',
                       rental_result = :rentalResult,
                       reject_code = :rejectCode,
                       result_detail = CAST(:resultDetail AS jsonb),
                       resolved_at = :resolvedAt
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """)
                .param("decisionId", decisionId)
                .param("rentalResult", rentalResult)
                .param("rejectCode", rejectCode)
                .param("resultDetail", resultDetail)
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .update();
    }

    @Override
    public int incrementCheckCountIfPending(String decisionId) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET check_count = check_count + 1
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """).param("decisionId", decisionId).update();
    }
}
