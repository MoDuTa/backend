package com.moduta.tenant.domain.tenant;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-TNT-12 정리 확인. 조회 가능 상태 비교용이며 승인이나 독립 관측의 유효성을 판정하지 않는다. */
@Repository
@RequiredArgsConstructor
public class GatewayVerificationEvidence {
    private final JdbcClient jdbc;

    public record Completion(String evidenceId, String type, Instant verifiedAt, Instant firstPodCheck) {}

    // 지연 도착 순서 대신 실제 확인 시각을 쓴다. 동시각 중복은 호출자가 보류한다.
    public List<Completion> latest(String tenantId, long endAppliedNo, int verifyRound) {
        return jdbc.sql("""
                SELECT e.evidence_id, e.verification_type, e.verified_at,
                    e.gateway_results #>> '{0,checkedAt}' AS first_check,
                    e.gateway_results #>> '{1,checkedAt}' AS second_check
                FROM status_history h JOIN gateway_evidence e ON e.history_id=h.history_id
                WHERE h.tenant_id=? AND h.applied_no=? AND h.operation_status='ENDED'
                  AND e.verify_round=? AND e.verified_at IS NOT NULL AND e.invalidated_at IS NULL
                ORDER BY e.verified_at DESC LIMIT 2
                """)
                .params(tenantId, endAppliedNo, verifyRound)
                .query((rs, n) -> {
                    var first = checkedAt(rs.getString("first_check"));
                    var second = checkedAt(rs.getString("second_check"));
                    return new Completion(
                            rs.getString("evidence_id"),
                            rs.getString("verification_type"),
                            rs.getTimestamp("verified_at").toInstant(),
                            first.isBefore(second) ? first : second);
                })
                .list();
    }

    private static Instant checkedAt(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ex) {
            throw new DataRetrievalFailureException("Gateway Pod 확인 시각 오류");
        }
    }
}
