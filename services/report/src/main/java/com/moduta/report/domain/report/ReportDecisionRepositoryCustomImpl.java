package com.moduta.report.domain.report;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
            int checkDelta,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET status = 'ACCEPTED',
                       rental_result = :rentalResult,
                       result_detail = CAST(:resultDetail AS jsonb),
                       status_after = :statusAfter,
                       check_count = check_count + :checkDelta,
                       resolved_at = :resolvedAt
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """)
                .param("decisionId", decisionId)
                .param("rentalResult", rentalResult)
                .param("resultDetail", resultDetail)
                .param("statusAfter", statusAfter.name())
                .param("checkDelta", checkDelta)
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .update();
    }

    @Override
    public int rejectDecisionIfPending(
            String decisionId,
            @Nullable String rentalResult,
            String rejectCode,
            @Nullable String resultDetail,
            int checkDelta,
            Instant resolvedAt) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET status = 'REJECTED',
                       rental_result = :rentalResult,
                       reject_code = :rejectCode,
                       result_detail = CAST(:resultDetail AS jsonb),
                       check_count = check_count + :checkDelta,
                       resolved_at = :resolvedAt
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """)
                .param("decisionId", decisionId)
                .param("rentalResult", rentalResult)
                .param("rejectCode", rejectCode)
                .param("resultDetail", resultDetail)
                .param("checkDelta", checkDelta)
                .param("resolvedAt", Timestamp.from(resolvedAt))
                .update();
    }

    @Override
    public int incrementCheckCountIfPending(String decisionId, int checkDelta) {
        return jdbc.sql("""
                UPDATE report_decision
                   SET check_count = check_count + :checkDelta
                 WHERE decision_id = :decisionId
                   AND status = 'PENDING'
                """)
                .param("decisionId", decisionId)
                .param("checkDelta", checkDelta)
                .update();
    }

    @Override
    public List<String> findPendingDecisionIdsOlderThan(Instant cutoff10m) {
        return jdbc.sql("""
                SELECT decision_id
                  FROM report_decision
                 WHERE status = 'PENDING'
                   AND decided_at <= :cutoff10m
                 ORDER BY decided_at ASC
                """)
                .param("cutoff10m", Timestamp.from(cutoff10m))
                .query(String.class)
                .list();
    }
}
