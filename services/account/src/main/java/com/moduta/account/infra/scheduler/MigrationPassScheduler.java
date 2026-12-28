package com.moduta.account.infra.scheduler;

import com.moduta.account.application.signup.ConfirmMigrationPass;
import com.moduta.account.infra.migration.MigrationPassInbox;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-29 이관 회원 일괄 등록 A2. 등록 API 호출과 독립적으로 고객센터 증빙을 받는다. */
@Component
@RequiredArgsConstructor
public class MigrationPassScheduler {
    private final MigrationPassInbox inbox;
    private final ConfirmMigrationPass confirm;

    @Scheduled(fixedDelay = 10000)
    @SchedulerLock(name = "F-ACC-29", lockAtMostFor = "PT1M", lockAtLeastFor = "PT9S")
    public void run() {
        inbox.tenants().forEach(confirm::execute);
    }
}
