package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.application.operatingquery.OperatingQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-14 운영 정책 사본 복구 */
@Service
@RequiredArgsConstructor
public class ReadOperatingSnapshot {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    // 한 문장에서 읽어 취소와 재계산이 동시에 와도 버전과 변경 순서가 다른 시점에서 섞이지 않는다.
    private static final String SNAPSHOT =
            """
            WITH history AS (
                SELECT tenant_id,max(change_no) AS last_no FROM policy_change
                WHERE tenant_id=? GROUP BY tenant_id
            ), versions AS (
                SELECT d.effective_at,d.effective_at<=statement_timestamp() AS is_current,
                    %s || jsonb_build_object('versionId',d.version_id,'effectiveAt',%s,
                        'changeNo',o.latest_change_no,'products',%s) AS item
                FROM history h JOIN document_version d ON d.tenant_id=h.tenant_id
                JOIN tenant_snapshot t ON t.tenant_id=d.tenant_id
                JOIN version_order o ON o.tenant_id=d.tenant_id AND o.version_id=d.version_id
                WHERE d.cancelled_at IS NULL AND (t.ended_at IS NULL OR d.effective_at<t.ended_at)
                  AND (d.effective_at>statement_timestamp()
                       OR d.version_id=(SELECT version_id FROM current_document WHERE tenant_id=h.tenant_id))
            )
            SELECT jsonb_build_object('tenantId',h.tenant_id,'lastChangeNo',h.last_no,'readAt',%s,
                'currentVersion',(SELECT item FROM versions WHERE is_current),
                'plannedVersions',coalesce((SELECT jsonb_agg(item ORDER BY effective_at) FROM versions
                    WHERE NOT is_current),'[]'::jsonb)),
                EXISTS (SELECT FROM tenant_snapshot t WHERE t.tenant_id=h.tenant_id AND
                       (t.is_end_pending OR (t.ended_at IS NOT NULL AND t.reconciled_at IS NULL)))
                OR EXISTS (SELECT FROM versions WHERE item IS NULL OR (item->>'changeNo')::bigint>h.last_no) AS incomplete
            FROM history h
            """.formatted(RULE_SQL, time("d.effective_at"), PRODUCTS_SQL, time("statement_timestamp()"));

    public JsonNode execute(String tenantId) {
        try {
            return jdbc.sql(SNAPSHOT)
                    .param(tenantId)
                    .query((r, n) -> {
                        if (r.getBoolean("incomplete")) throw POL_SNAPSHOT_UNAVAILABLE.failure();
                        return json.readTree(r.getString(1));
                    })
                    .optional()
                    .orElseThrow(POL_TENANT_NOT_FOUND::failure);
        } catch (DataAccessException e) {
            throw POL_SNAPSHOT_UNAVAILABLE.failure();
        }
    }
}
