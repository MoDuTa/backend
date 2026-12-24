package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.domain.PolicyError.*;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-POL-14 지자체별 마지막 변경 순서 대조 */
@Service
@RequiredArgsConstructor
public class ListOperatingChangeOrders {
    private final JdbcClient jdbc;

    public record Order(String tenantId, long lastChangeNo) {}

    public List<Order> execute(@Nullable String tenantId) {
        try {
            String scope = tenantId == null ? "" : tenantId;
            var rows = jdbc.sql("""
                    SELECT tenant_id,max(change_no) FROM policy_change
                    WHERE tenant_id IS NOT NULL AND (?='' OR tenant_id=?)
                    GROUP BY tenant_id ORDER BY tenant_id
                    """)
                    .params(scope, scope)
                    .query((r, n) -> new Order(r.getString(1), r.getLong(2)))
                    .list();
            if (tenantId != null && rows.isEmpty()) throw POL_TENANT_NOT_FOUND.failure();
            return rows;
        } catch (DataAccessException e) {
            throw POL_SNAPSHOT_UNAVAILABLE.failure();
        }
    }
}
