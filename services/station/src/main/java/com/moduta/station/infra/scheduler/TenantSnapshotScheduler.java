package com.moduta.station.infra.scheduler;

import com.moduta.station.application.beacon.RecoverInspections;
import com.moduta.station.application.copy.ReconcileTenantSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-STN-12 지자체 상태·정보 변경 반영. 재기동 직후 한 번, 이후 매일 대조한다. */
@Component
@Profile("!test")
@RequiredArgsConstructor
public class TenantSnapshotScheduler {
    private final ReconcileTenantSnapshot reconcile;
    private final com.moduta.station.application.stock.RecoverStock stock;
    private final RecoverInspections inspections;

    @Scheduled(fixedDelayString = "P1D")
    public void run() {
        reconcile.execute(true);
        inspections.execute(null);
        stock.execute(null);
    }
}
