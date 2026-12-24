package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.application.operatingquery.OperatingQueries.*;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.AuditDeniedAccess;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-06 관리자 지자체 정책 버전 목록 */
@Service
@RequiredArgsConstructor
public class ListOperatingVersions {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AuditDeniedAccess denied;

    private static final String LIST = VERSIONS + "SELECT " + ADMIN + """
            FROM versions d JOIN version_order o USING (tenant_id,version_id)
            WHERE d.tenant_id=? AND (?='' OR d.state=?)
              AND (?='' OR (d.effective_at,d.change_no) < (SELECT effective_at,change_no FROM document_version
                    WHERE tenant_id=d.tenant_id AND version_id=?))
            ORDER BY d.effective_at DESC,d.change_no DESC LIMIT ?
            """;

    @Transactional(readOnly = true)
    public List<JsonNode> execute(
            CurrentUser user, @Nullable String requestedTenant, String status, int size, @Nullable String cursor) {
        if (user.tenantId() == null) throw POL_FORBIDDEN.failure();
        String tenant = user.tenantId().value();
        if (requestedTenant != null && !requestedTenant.equals(tenant)) {
            if (requestedTenant.matches("(?!000)[0-9]{3}"))
                denied.execute(user, "API-POL-10", "OUT_OF_SCOPE", null, null, requestedTenant);
            throw POL_FORBIDDEN.failure();
        }
        if (size < 1 || size > 100 || !status.matches("ACTIVE|PLANNED|PAST|CANCELLED|"))
            throw POL_INVALID_INPUT.failure();
        String after = cursor == null ? "" : cursor;
        return jdbc.sql(LIST)
                .params(tenant, status, status, after, after, size + 1)
                .query((r, n) -> json.readTree(r.getString(1)))
                .list();
    }
}
