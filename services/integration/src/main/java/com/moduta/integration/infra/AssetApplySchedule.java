package com.moduta.integration.infra;

import com.moduta.integration.application.ApplyAssets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class AssetApplySchedule {
    private final JdbcClient db;
    private final ApplyAssets apply;

    @net.javacrumbs.shedlock.spring.annotation.SchedulerLock(name = "F-ITG-04-apply", lockAtMostFor = "PT10M")
    @Scheduled(fixedDelayString = "PT1S")
    public void execute() {
        for (var id : db.sql(
                        "select submission_id from asset_submission where (status in ('READY','APPLYING') or (status='HELD' and next_attempt_at is not null)) and (next_attempt_at is null or next_attempt_at<=now()) order by accepted_at limit 20")
                .query(String.class)
                .list()) {
            try {
                apply.execute(id);
            } catch (RuntimeException e) {
                log.warn("자산 반영 결과 재확인 제출 번호={} 원인 유형={}", id, e.getClass().getSimpleName());
            }
        }
    }
}
