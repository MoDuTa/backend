package com.moduta.integration.infra;

import com.moduta.integration.application.CloseDroppedMembers;
import com.moduta.integration.application.RegisterMembers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ITG-09·15 검증된 현재 판에서 아직 끝나지 않은 회원 작업만 재개한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MemberRegistrationSchedule {
    private final JdbcClient db;
    private final RegisterMembers register;
    private final CloseDroppedMembers close;
    private final Environment environment;

    private record Work(String id, String org, String version, boolean closing, boolean registration) {}

    @Scheduled(initialDelayString = "${moduta.migration.registration-start-delay:PT30S}", fixedDelayString = "PT5M")
    @SchedulerLock(name = "F-ITG-09-registration", lockAtMostFor = "PT1H")
    public void execute() {
        var work = db.sql("""
 select b.migration_id,b.legacy_org_id,b.source_version,b.phase='FINAL' and (exists(
 select from migration_file f join temporary_record t using(file_id) where f.migration_id=b.migration_id and f.kind='DROPPED') or exists(select from transfer_request where purpose='MEMBER_CLOSE' and status in ('PROCESSING','HELD'))),
 exists(select from migration_member m where m.migration_id=b.migration_id and (m.status in ('STAGED','REGISTERING') or (m.status='HELD' and m.hold_reason='ITG_ACCOUNT_DEFERRED')))
 from migration b join tenant_state s on s.singleton_id=1
 where b.is_current and b.status='VERIFIED' and b.revoked_at is null and s.status in ('READY','ACTIVE')
 and b.phase in ('ROSTER','FINAL') and (b.phase='FINAL' or not exists(
 select from migration newer where newer.legacy_org_id=b.legacy_org_id and newer.phase='FINAL' and newer.is_current and newer.status='VERIFIED'))
 order by b.verified_at,b.migration_id
 """)
                .query((r, i) ->
                        new Work(r.getString(1), r.getString(2), r.getString(3), r.getBoolean(4), r.getBoolean(5)))
                .list();
        for (var w : work) {
            if (w.closing) {
                try {
                    close.execute(w.id);
                } catch (RuntimeException e) {
                    log.warn("회원 종료 재확인 필요 판={} 유형={}", w.id, e.getClass().getSimpleName());
                }
            }
            if (!w.registration
                    || !environment.getProperty("moduta.migration.registration-enabled", Boolean.class, false))
                continue;
            var names = db.sql("""
select distinct t.normalized_data->>'serviceName' from temporary_record t join migration_member m using(member_id)
join migration_file f using(file_id) where m.migration_id=? and f.kind='MEMBER' and t.normalized_data->>'serviceName' is not null limit 2
""").param(w.id).query(String.class).list();
            String name = names.isEmpty()
                    ? environment.getProperty("moduta.migration.service-name." + w.org + "." + w.version, "")
                    : names.size() == 1 ? names.getFirst() : "";
            if (name.isBlank() || name.length() > 100) {
                log.warn("승인한 서비스 표시명 확인 필요 판={}", w.id);
                continue;
            }
            try {
                register.execute(w.id, name);
            } catch (RuntimeException e) {
                log.warn("회원 등록 재확인 필요 판={} 유형={}", w.id, e.getClass().getSimpleName());
            }
        }
    }
}
