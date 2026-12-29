package com.moduta.integration.infra;

import com.moduta.integration.application.AssetPermission;
import com.moduta.integration.application.AssetRefusals;
import com.moduta.integration.application.RunTenantFollowups;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ITG-15 기동 및 5분 주기 후속 작업·거절 재확인, 일일 지자체 원본 대조 */
@Component
@RequiredArgsConstructor
public class TenantStatusSchedule {
    private final AssetPermission permission;
    private final RunTenantFollowups followups;
    private final AssetRefusals refusals;

    // 주기 실행은 한 Pod에 맡기고 잠금 만료 후에는 작업별 선점 번호로 중복 처리를 막는다.
    @Scheduled(fixedDelayString = "PT5M")
    @SchedulerLock(name = "F-ITG-15-tenant-followup", lockAtMostFor = "270s", lockAtLeastFor = "1m")
    public void runFollowups() {
        followups.execute();
    }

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
