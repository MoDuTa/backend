package com.moduta.policy.application.document;

import static com.moduta.policy.application.document.DocumentQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import lombok.RequiredArgsConstructor;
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

    public JsonNode execute(String id, boolean admin) {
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
                .orElseThrow(POL_VERSION_NOT_FOUND::failure);
        if (!admin) {
            result.remove("isCurrent");
            if (result.hasNonNull("tenantId"))
                queries.visible(result.get("tenantId").asString());
        }
        return result;
    }
}
