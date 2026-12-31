package com.moduta.policy.application.operating;

import com.moduta.policy.application.operating.ApplyTenantInfo.Info;
import com.moduta.policy.application.operating.ReconcileTenant.Trigger;
import com.moduta.policy.infra.client.TenantClient;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-POL-16 지자체 변경 반영과 정기 대조. 목록이 불완전해도 기존 지자체의 종료 여부는 확인한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconcileTenantClosures {
    private final JdbcClient jdbc;
    private final TenantClient tenant;
    private final ReconcileTenant reconcile;
    private final ApplyTenantInfo names;

    public enum Scope {
        DAILY,
        DUE
    }

    public void execute(Scope scope) {
        if (scope == Scope.DUE) {
            var due = jdbc.sql("""
                    SELECT tenant_id FROM tenant_snapshot WHERE reconciled_at IS NULL
                    AND (scheduled_end_at<=statement_timestamp() OR ended_at IS NOT NULL OR is_end_pending)
                    ORDER BY tenant_id
                    """).query(String.class).list();
            check(due, Map.of());
            return;
        }
        var ids = new TreeSet<>(jdbc.sql("SELECT tenant_id FROM tenant_snapshot WHERE reconciled_at IS NULL")
                .query(String.class)
                .list());
        var listed = directory();
        ids.addAll(listed.keySet());
        check(ids, listed);
    }

    private Map<String, Info> directory() {
        try {
            var directory = tenant.directory().data();
            if (directory == null
                    || directory.checkedAt() == null
                    || directory.tenants() == null
                    || directory.totalCount() != directory.tenants().size())
                throw new IllegalStateException("지자체 목록 건수 불일치");
            var listed = new HashMap<String, Info>();
            for (var entry : directory.tenants()) {
                var info = new Info(entry.tenantId(), entry.tenantName(), entry.infoChangeNo());
                if (listed.put(info.tenantId(), info) != null) throw new IllegalStateException("지자체 목록 번호 중복");
            }
            return Map.copyOf(listed);
        } catch (RuntimeException e) {
            log.warn("F-POL-16 지자체 목록을 확인할 수 없어 기존 번호만 대조합니다", e);
            return Map.of();
        }
    }

    private void check(Iterable<String> ids, Map<String, Info> listed) {
        for (String id : ids) {
            var trigger = Trigger.CLOSURE;
            var info = listed.get(id);
            if (info != null) {
                try {
                    names.execute(info);
                    trigger = Trigger.DAILY;
                } catch (RuntimeException e) {
                    log.warn("F-POL-16 이름 반영 실패로 종료 여부만 대조합니다 tenantId={}", id, e);
                }
            }
            try {
                reconcile.execute(id, trigger);
            } catch (RuntimeException e) {
                log.warn("F-POL-16 지자체 대조 실패 tenantId={}", id, e);
            }
        }
    }
}
