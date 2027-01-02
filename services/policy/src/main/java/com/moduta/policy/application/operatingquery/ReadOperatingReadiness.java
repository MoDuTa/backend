package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.application.operatingquery.OperatingQueries.time;
import static com.moduta.policy.domain.PolicyError.*;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-10 지자체 활성화·재개 준비 확인 */
@Service
@RequiredArgsConstructor
public class ReadOperatingReadiness {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    // latest_policy_import는 미수신 지자체도 포함한다. 현재 버전과 이관 확정 버전은 서로 다를 수 있다.
    private static final String READINESS = """
            SELECT jsonb_build_object(
                'tenantId',i.tenant_id,'hasCurrentPolicy',d.version_id IS NOT NULL,
                'currentVersionId',d.version_id,
                'sellingProductCount',(SELECT count(*) FROM pass_product p
                    WHERE p.tenant_id=i.tenant_id AND p.version_id=d.version_id AND p.sale_status='SELLING'),
                'importStatus',i.import_status,'sourceRevision',i.source_revision,
                'confirmedVersionId',i.confirmed_version_id,'checkedAt',%s)
            FROM latest_policy_import i
            LEFT JOIN current_document d ON d.tenant_id=i.tenant_id
            WHERE i.tenant_id=?
            """.formatted(time("statement_timestamp()"));

    public JsonNode execute(String tenantId) {
        try {
            return jdbc.sql(READINESS)
                    .param(tenantId)
                    .query((r, n) -> json.readTree(r.getString(1)))
                    .optional()
                    .orElseThrow(POL_TENANT_NOT_FOUND::failure);
        } catch (DataAccessException e) {
            throw POL_SNAPSHOT_UNAVAILABLE.failure();
        }
    }
}
