package com.moduta.station.application.station;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
class StationImportSchedule {
    private final JdbcClient db;
    private final ProcessStationImports process;

    @Scheduled(fixedDelayString = "PT10S")
    public void execute() {
        for (String id : db.sql(
                        "select job_id from import_attempt where status in ('READY','RUNNING','HELD') order by updated_at limit 20")
                .query(String.class)
                .list()) {
            try {
                process.execute(id);
            } catch (org.springframework.dao.DataAccessException | com.moduta.common.core.error.BusinessException e) {
                log.warn("일괄 등록 재확인 작업={} 유형={}", id, e.getClass().getSimpleName());
            }
        }
    }
}
