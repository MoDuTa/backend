package com.moduta.billing.domain.opscase;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 사람이 확인할 건(ERD 3.16)과 그 이력(ERD 3.17). */
@Repository
@RequiredArgsConstructor
public class OpsCaseRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 건을 열고 연 이력을 함께 남긴다. 같은 종류의 같은 대상이 이미 있으면 0 */
    public int insertIfAbsent(OpsCase opsCase) {
        @Nullable Map<String, ?> detail = opsCase.detail();
        return jdbc.sql("""
                WITH opened AS (
                    INSERT INTO ops_case
                        (case_id, case_type, handling, target_type, target_id, tenant_id, user_id, detail, opened_at)
                    VALUES (:caseId, :type, :handling, :target, :targetId, :tenantId, :userId, CAST(:detail AS jsonb),
                            :openedAt)
                    ON CONFLICT (case_type, target_type, target_id) DO NOTHING
                    RETURNING case_id, opened_at
                )
                INSERT INTO ops_case_history (case_id, action, actor_type, occurred_at)
                SELECT case_id, 'OPENED', 'SYSTEM', opened_at FROM opened
                """)
                .param("caseId", opsCase.caseId())
                .param("type", opsCase.type().name())
                .param("handling", opsCase.type().getHandling().name())
                .param("target", opsCase.target().name())
                .param("targetId", opsCase.targetId())
                .param("tenantId", opsCase.tenantId(), Types.VARCHAR)
                .param("userId", opsCase.userId(), Types.VARCHAR)
                .param("detail", detail == null ? null : json.writeValueAsString(detail), Types.VARCHAR)
                .param("openedAt", opsCase.openedAt())
                .update();
    }

    /** 환불이 완료된 정정의 차액 환불 실패 건을 닫고 이력을 남긴다(D-BIL-51). 앞 시도에서 연 건도 닫는다. */
    public int closeDiffRefundFailures(String rentalId, long revision, OffsetDateTime closedAt) {
        return jdbc.sql("""
                WITH closed AS (
                    UPDATE ops_case SET status = 'CLOSED', closed_at = :closedAt
                    WHERE case_type = 'DIFF_REFUND_FAILED' AND target_type = 'DIFF_REFUND' AND status = 'OPEN'
                      AND target_id IN (SELECT refund_reason_id FROM diff_refund
                                        WHERE rental_id = :rentalId AND revision = :revision)
                    RETURNING case_id
                )
                INSERT INTO ops_case_history (case_id, action, actor_type, occurred_at)
                SELECT case_id, 'CLOSED', 'SYSTEM', :closedAt FROM closed
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .param("closedAt", closedAt)
                .update();
    }
}
