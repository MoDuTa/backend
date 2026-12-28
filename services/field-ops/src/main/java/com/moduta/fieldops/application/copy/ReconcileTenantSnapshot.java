package com.moduta.fieldops.application.copy;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.fieldops.application.port.TenantSource;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 하루 한 번 지자체 상태 사본(API-TNT-29)을 대조한다. 원본 조회는 트랜잭션 밖에서 실행한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileTenantSnapshot {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final TenantSource source;
    private final ApplyTenantSnapshot apply;
    private final Clock clock;
    private final TransactionTemplate tx;

    public void execute() {
        LocalDate today = LocalDate.now(clock.withZone(KST));
        int claimed = jdbc.sql("""
                insert into copy_sync(target, last_run_on) values('TENANT', ?)
                on conflict(target) do update set last_run_on = excluded.last_run_on
                where copy_sync.last_run_on is null or copy_sync.last_run_on < excluded.last_run_on
                """).param(today).update();
        if (claimed != 1) return;

        String tenantId = names.tenantId().orElseThrow().value();
        JsonNode data;
        try {
            data = source.status(tenantId);
        } catch (RemoteCallException | RestClientException e) {
            log.warn("지자체 상태 대조 건너뜀: {}", e.getClass().getSimpleName());
            return;
        }

        tx.executeWithoutResult(status -> {
            apply.execute(data, false);
            jdbc.sql("""
                    update copy_sync
                       set resume_cursor = null,
                           last_success_at = now()
                     where target = 'TENANT' and last_run_on = ?
                    """).param(today).update();
        });
    }
}
