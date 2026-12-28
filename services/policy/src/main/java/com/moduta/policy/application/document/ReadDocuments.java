package com.moduta.policy.application.document;

import static com.moduta.policy.application.document.DocumentQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-01 공개 문서 조회, F-POL-06 관리자 약관 조회 */
@Service
@RequiredArgsConstructor
public class ReadDocuments {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DocumentQueries queries;

    public record Query(boolean admin, String type, String tenantId, String status, int size, String after) {}

    public List<JsonNode> execute(Query c) {
        if (c.size() < 1
                || c.size() > 100
                || !((c.type().equals("TERMS") && c.tenantId().isEmpty())
                        || (c.type().equals("LOCAL") && c.tenantId().matches("(?!000)[0-9]{3}")))
                || !c.status().matches("ACTIVE|PLANNED|PAST|CANCELLED|")) throw POL_INVALID_INPUT.failure();
        if (!c.tenantId().isEmpty()) queries.visible(c.tenantId());
        var sql = VERSIONS + "SELECT (" + FIELDS + (c.admin() ? ADMIN : PUBLIC)
                + ")::text, closure_pending FROM versions v WHERE coalesce(tenant_id,'')=? AND (? OR state<>'CANCELLED') AND (?='' OR state=?) AND (?='' OR (effective_at,change_no)<(SELECT effective_at,change_no FROM versions WHERE version_id=?)) ORDER BY effective_at DESC,change_no DESC LIMIT ?";
        var rows = jdbc.sql(sql)
                .params(c.tenantId(), c.admin(), c.status(), c.status(), c.after(), c.after(), c.size() + 1)
                .query((r, n) -> {
                    if (!c.admin() && r.getBoolean("closure_pending")) throw POL_TENANT_STATUS_UNAVAILABLE.failure();
                    return json.readTree(r.getString(1));
                })
                .list();
        // 마지막 페이지에는 보류 상태를 확인할 문서 행이 없을 수 있다.
        if (rows.isEmpty()
                && !c.admin()
                && !c.tenantId().isEmpty()
                && jdbc.sql("""
                SELECT EXISTS (SELECT FROM tenant_snapshot WHERE tenant_id=?
                    AND (is_end_pending OR (ended_at IS NOT NULL AND reconciled_at IS NULL)))
                """).param(c.tenantId()).query(Boolean.class).single())
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        return rows;
    }
}
