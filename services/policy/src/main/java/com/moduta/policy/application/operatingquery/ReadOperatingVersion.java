package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.application.operatingquery.OperatingQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import com.moduta.policy.domain.PolicyIds;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-06 관리자 지자체 정책 버전 상세 */
@Service
@RequiredArgsConstructor
public class ReadOperatingVersion {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AuditDeniedAccess denied;

    private static final String DETAIL = VERSIONS + "SELECT " + ADMIN + """
            ||jsonb_build_object('body',d.body,'previousVersionId',d.previous_version_id,'cancelReason',d.cancel_reason,
              'directChangeItems',CASE WHEN jsonb_typeof(d.direct_changes)='array' THEN d.direct_changes
                ELSE coalesce(d.direct_changes->'directChangeItems','[]'::jsonb) END,
              'directChangeMonths',coalesce(d.direct_changes->'directChangeMonths','[]'::jsonb),
              'directChangeFields',coalesce(d.direct_changes->'directChangeFields','[]'::jsonb),
              'rule',%s,'products',%s,'lastChangeNo',(SELECT max(change_no) FROM policy_change WHERE tenant_id=d.tenant_id))
            FROM versions d JOIN version_order o USING (tenant_id,version_id)
            WHERE d.tenant_id=? AND d.version_id=?
            """.formatted(RULE_SQL, PRODUCTS_SQL);

    @Transactional(readOnly = true)
    public JsonNode execute(CurrentUser user, String versionId) {
        if (user.tenantId() == null) throw POL_FORBIDDEN.failure();
        PolicyIds.requireValid(versionId);
        var tenant = user.tenantId().value();
        var row = jdbc.sql(DETAIL)
                .params(tenant, versionId)
                .query((r, n) -> json.readTree(r.getString(1)))
                .optional();
        if (row.isPresent()) return row.get();
        // 플랫폼 약관의 관할은 NULL이다. 존재하지 않는 버전과 구분해 접근 거절만 감사한다.
        record Target(@Nullable String tenantId) {}
        jdbc.sql("SELECT tenant_id FROM document_version WHERE version_id=? AND tenant_id IS DISTINCT FROM ?")
                .params(versionId, tenant)
                .query((r, n) -> new Target(r.getString(1)))
                .optional()
                .ifPresent(target ->
                        denied.execute(user, "API-POL-11", "OUT_OF_SCOPE", versionId, null, target.tenantId()));
        throw POL_VERSION_NOT_FOUND.failure();
    }
}
