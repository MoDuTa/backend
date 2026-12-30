package com.moduta.billing.domain.opscase;

import lombok.RequiredArgsConstructor;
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
                .param("tenantId", opsCase.tenantId())
                .param("userId", opsCase.userId())
                .param("detail", json.writeValueAsString(opsCase.detail()))
                .param("openedAt", opsCase.openedAt())
                .update();
    }
}
