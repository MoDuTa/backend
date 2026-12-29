package com.moduta.integration.infra;

import com.moduta.integration.application.RecoverMember;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class MemberExpirySchedule {
    private final JdbcClient db;
    private final RecoverMember recovery;

    @Scheduled(cron = "0 30 2 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ITG-15-expiry", lockAtMostFor = "PT6H")
    public void execute() {
        var ids = db.sql("""
 select o.origin_id from member_origin o join tenant_state t on t.singleton_id=1
 where t.status<>'ENDED' and t.service_opened_at+interval '3 years'<=now()
 and o.terminated_at is null and o.is_first_login_pending is not false
 and exists(select from migration_member m where m.origin_id=o.origin_id and m.status not in ('ENDED','COMPLETED'))
 order by o.origin_id
 """).query(String.class).list();
        for (var id : ids) {
            try {
                recovery.execute(id);
            } catch (RuntimeException e) {
                log.warn("이관 기한 재확인 보류 유형={}", e.getClass().getSimpleName());
            }
        }

        checkWaiting();
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @SchedulerLock(name = "F-ITG-15-expiry", lockAtMostFor = "PT6H")
    public void catchUp() {
        checkWaiting();
    }

    private void checkWaiting() {
        var now = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Seoul"));
        var day = now.toLocalTime().isBefore(java.time.LocalTime.of(2, 30))
                ? now.toLocalDate().minusDays(1)
                : now.toLocalDate();
        for (String id : recovery.dueWaiting(day)) {
            try {
                recovery.checkWaiting(id);
            } catch (RuntimeException e) {
                log.warn("가입 대기 재확인 보류 유형={}", e.getClass().getSimpleName());
            }
        }
    }
}
