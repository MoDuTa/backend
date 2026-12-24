package com.moduta.policy.application.document;

import static com.moduta.policy.application.document.DocumentQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-01 공개 문서 원문, F-POL-06 관리자 약관 상세 */
@Service
@RequiredArgsConstructor
public class ReadDocument {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DocumentQueries queries;
    private final AuditDeniedAccess denied;

    public JsonNode execute(String id, @Nullable CurrentUser administrator) {
        boolean admin = administrator != null;
        var sql = VERSIONS + "SELECT (" + FIELDS
                + (admin
                        ? ADMIN
                                + "||jsonb_build_object('body',body,'previousVersionId',previous_version_id,'cancelReason',cancel_reason,'lastChangeNo',(SELECT max(change_no) FROM policy_change WHERE tenant_id IS NULL))"
                        : PUBLIC + LOCAL)
                + ")::text FROM versions v WHERE version_id=? AND (? OR tenant_id IS NULL)";
        var result = jdbc.sql(sql)
                .params(id, !admin)
                .query((r, n) -> (ObjectNode) json.readTree(r.getString(1)))
                .optional()
                .orElseThrow(() -> {
                    if (administrator != null) {
                        jdbc.sql("SELECT tenant_id FROM document_version WHERE version_id=? AND tenant_id IS NOT NULL")
                                .param(id)
                                .query(String.class)
                                .optional()
                                .ifPresent(tenant ->
                                        denied.execute(administrator, "API-POL-07", "OUT_OF_SCOPE", id, null, tenant));
                    }
                    return POL_VERSION_NOT_FOUND.failure();
                });
        if (!admin) {
            result.remove("isCurrent");
            if (result.hasNonNull("tenantId"))
                queries.visible(result.get("tenantId").asString());
        }
        return result;
    }
}
