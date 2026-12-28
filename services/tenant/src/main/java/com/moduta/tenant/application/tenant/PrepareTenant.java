package com.moduta.tenant.application.tenant;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-11 준비 전환. 배포보다 먼저 온 변경은 보류한 뒤 배포 완료와 같은 잠금 아래 재검사한다. */
@Service
@RequiredArgsConstructor
public class PrepareTenant {
    private final TenantTransitions transitions;
    private final JdbcClient jdbc;

    @Transactional
    public void execute(String id, UUID event, Instant changedAt) {
        var area = transitions.find(id, true).orElse(null);
        if (area == null) {
            transitions.warn(
                    id,
                    "TNT_UNKNOWN_TENANT_EVENT",
                    event.toString(),
                    Map.of("tenantId", id, "sourceEvent", "EV-ACC-07"));
            return;
        }
        if (!area.status().equals("REGISTERED")) return;
        if (!area.deployment().equals("COMPLETED")) {
            jdbc.sql("""
                INSERT INTO pending_preparation(tenant_id,event_id,changed_at) VALUES(?,?,?)
                ON CONFLICT(tenant_id) DO NOTHING
                """).params(id, event, Timestamp.from(changedAt)).update();
            return;
        }
        transitions.apply(area, null, null, null, null);
        jdbc.sql("DELETE FROM pending_preparation WHERE tenant_id=?").param(id).update();
    }
}
