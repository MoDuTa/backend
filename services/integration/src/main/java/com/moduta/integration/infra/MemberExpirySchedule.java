package com.moduta.integration.infra;

import com.moduta.integration.application.RecoverMember;
import com.moduta.integration.application.WaitingChecks;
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
    private final WaitingChecks waiting;

    @Scheduled(
            cron = "0 ${moduta.migration.expiry-minute:30} ${moduta.migration.expiry-hour:2} * * *",
            zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ITG-15-expiry", lockAtMostFor = "PT6H")
    public void execute() {
        var ids = db.sql("""
 select o.origin_id from member_origin o join tenant_state t on t.singleton_id=1
 where t.status<>'ENDED' and member_deadline(o.origin_id,t.service_opened_at)<=now()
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

    @Scheduled(initialDelayString = "PT5S")
    @SchedulerLock(name = "F-ITG-15-expiry", lockAtMostFor = "PT6H")
    public void catchUp() {
        execute();
    }

    private void checkWaiting() {
        var now = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Seoul"));
        var day =
                now.toLocalTime().isBefore(waiting.cutoff()) ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        waiting.execute(day);
    }

    @Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT15S")
    @SchedulerLock(name = "F-ITG-15-expiry", lockAtMostFor = "PT6H")
    public void retryWaiting() {
        waiting.retryDue();
    }

    private final com.moduta.integration.application.RetentionNotice notices;

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @SchedulerLock(name = "F-ITG-15-retention", lockAtMostFor = "PT1H")
    public void notifyRetention() {
        var pending = db.sql(
                        "select migration_id from migration where is_current and phase='FINAL' and status='VERIFIED' and revoked_at is null and phone_checked_at is not null and retention_notified_at is null order by verified_at")
                .query(String.class)
                .list();
        for (var id : pending) {
            try {
                if (notices.send(id))
                    db.sql(
                                    "update migration set retention_notified_at=clock_timestamp() where migration_id=? and is_current and status='VERIFIED' and revoked_at is null and retention_notified_at is null")
                            .param(id)
                            .update();
            } catch (RuntimeException e) {
                log.warn("Account retention notice deferred: {}", e.getClass().getSimpleName());
            }
        }
    }
}
