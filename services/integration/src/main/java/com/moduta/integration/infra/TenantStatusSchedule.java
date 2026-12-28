package com.moduta.integration.infra;

import com.moduta.integration.application.AssetPermission;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ITG-15 기동 시와 매일 한 번 지자체 원본 대조 */
@Component
@RequiredArgsConstructor
public class TenantStatusSchedule {
    private final AssetPermission permission;
    private final com.moduta.integration.application.AssetRefusals refusals;

    @Scheduled(fixedDelayString = "PT5M")
    @SchedulerLock(name = "F-ITG-15-asset-status", lockAtMostFor = "270s", lockAtLeastFor = "1m")
    public void checkRejectedAssets() {
        refusals.recheck();
    }

    @Scheduled(fixedDelayString = "P1D")
    @SchedulerLock(name = "F-ITG-15", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void reconcile() {
        permission.refresh();
    }
}
