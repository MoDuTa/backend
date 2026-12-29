package com.moduta.account.application.staff;

import com.moduta.account.infra.client.TenantStatusClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-23 지자체 상태 변경 반영. API-TNT-29 무응답은 준비 확인으로 간주하지 않는다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconcileAccountTenants {
    private final JdbcClient jdbc;
    private final TenantStatusClient tenant;
    private final PrepareTenantClosure prepare;
    private final ApplyTenantChange apply;
    private final FinishTenantChange finish;

    public void execute(boolean daily) {
        var ids = jdbc.sql("""
            SELECT tenant_id FROM tenant_followup WHERE ? OR
            (ended_at IS NOT NULL AND pending_work->>'alerted'='true' AND pending_work->>'manualRetryNo'=applied_no::text) OR
            ((pending_work->>'masterAccountId' IS NOT NULL OR pending_work->>'closing'='true' OR pending_work->>'ready'='true')
            AND coalesce((pending_work->>'attempts')::int,0)<10)
            ORDER BY tenant_id
            """).param(daily).query(String.class).list();
        for (String id : ids) {
            try {
                if (!daily && jdbc.sql("""
            UPDATE tenant_followup SET pending_work=pending_work||jsonb_build_object('attempts',coalesce((pending_work->>'attempts')::int,0)+1)
            WHERE tenant_id=? AND (pending_work->>'masterAccountId' IS NOT NULL OR pending_work->>'closing'='true' OR pending_work->>'ready'='true')
            AND coalesce((pending_work->>'attempts')::int,0)<10
            """).param(id).update() == 0) {
                    // 횟수를 소진한 종료 건은 운영자가 지정한 실제 종료 번호일 때만 한 번 재개한다.
                    finish.execute(id, true);
                    continue;
                }
                try {
                    var source = tenant.latest(id);
                    if (source != null && source.data() != null) {
                        var change = TenantChange.read(id, source.data(), true);
                        prepare.execute(change, () -> apply.execute(change));
                    }
                } catch (RuntimeException failure) {
                    log.warn("지자체 원본을 확인하지 못해 저장된 제한을 유지합니다. 지자체={}", id);
                }
                // 원본이 일시 중단돼도 이미 확정한 종료는 끝까지 처리한다.
                finish.execute(id, false);
            } catch (RuntimeException failure) {
                log.warn("지자체 계정 후속 처리를 완료하지 못했습니다. 지자체={}", id);
            }
        }
    }
}
