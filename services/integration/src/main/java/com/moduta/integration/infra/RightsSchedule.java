package com.moduta.integration.infra;

import com.moduta.integration.application.TransferRights;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ITG-10 권리 전송 주기 관리 */
@Component
@RequiredArgsConstructor
@Slf4j
class RightsSchedule {
    private final TransferRights transfer;
    private final com.moduta.integration.application.AssetPermission permission;

    @Scheduled(fixedDelayString = "PT1S", initialDelayString = "PT1M")
    @SchedulerLock(name = "F-ITG-10-rights", lockAtMostFor = "PT10M")
    public void execute() {
        transfer.checkPayments();
        var users = transfer.pendingUsers();
        if (users.isEmpty() || permission.refresh() < 0) return;
        for (String user : users) {
            try {
                transfer.execute(user);
            } catch (RuntimeException ex) {
                log.warn("회원 권리 처리 보류 유형={}", ex.getClass().getSimpleName());
            }
        }
    }
}
