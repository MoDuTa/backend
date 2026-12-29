package com.moduta.billing.domain.opscase;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 수동 확인 건(ERD 3.16). */
@Repository
@RequiredArgsConstructor
public class OpsCaseRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * 구매 주문의 결제 결과를 담당자에게 배정해 확인할 건으로 남긴다. 같은 주문에 같은 종류가 이미 있으면 0이다.
     *
     * @param detail 받은 값과 저장한 값
     */
    public int insertOrderCaseIfAbsent(
            String caseId,
            OpsCaseType type,
            String orderId,
            String tenantId,
            String userId,
            Map<String, ?> detail,
            OffsetDateTime openedAt) {
        return jdbc.sql("""
                INSERT INTO ops_case
                    (case_id, case_type, handling, target_type, target_id, tenant_id, user_id, detail, opened_at)
                VALUES (:caseId, :type, 'ASSIGN', 'ORDER', :orderId, :tenantId, :userId, CAST(:detail AS jsonb), :openedAt)
                ON CONFLICT (case_type, target_type, target_id) DO NOTHING
                """)
                .param("caseId", caseId)
                .param("type", type.name())
                .param("orderId", orderId)
                .param("tenantId", tenantId)
                .param("userId", userId)
                .param("detail", json.writeValueAsString(detail))
                .param("openedAt", openedAt)
                .update();
    }
}
