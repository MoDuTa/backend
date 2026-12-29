package com.moduta.station.infra.scheduler;

import com.moduta.station.application.station.ProcessStationImports;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-STN-05·10 일괄 등록 작업 실행 주기. */
@Component
@RequiredArgsConstructor
@Slf4j
public class StationImportSchedule {
    private final JdbcClient db;
    private final com.moduta.station.application.copy.ApplyTenantSnapshot snapshots;
    private final com.moduta.station.application.copy.ReconcileTenantSnapshot reconcile;
    private final ProcessStationImports process;

    @net.javacrumbs.shedlock.spring.annotation.SchedulerLock(name = "F-STN-05-import", lockAtMostFor = "PT10M")
    @Scheduled(fixedDelayString = "PT10S", initialDelayString = "${moduta.station.import-start-delay:PT10S}")
    public void execute() {
        if (!snapshots.hasReconciledStatus()) {
            reconcile.execute(false);
            if (!snapshots.hasReconciledStatus()) return;
        }
        var jobs = db.sql(
                        "select job_id from import_attempt where status in ('READY','RUNNING','HELD') order by updated_at limit 20")
                .query(String.class)
                .list();
        if (jobs.isEmpty()) return;
        for (String id : jobs) {
            try {
                process.execute(id);
            } catch (org.springframework.dao.DataAccessException | com.moduta.common.core.error.BusinessException e) {
                log.warn("일괄 등록 재확인 작업={} 유형={}", id, e.getClass().getSimpleName());
            }
        }
    }
}
