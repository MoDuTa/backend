package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** D-ITG-55. 종료 확정 뒤 안내 대상의 원래 요청 번호를 먼저 보존한다. */
@lombok.extern.slf4j.Slf4j
@Component
@RequiredArgsConstructor
public class EndPendingMembers {
    private final JdbcClient db;
    private final BusinessNumbers numbers;
    private final Environment environment;

    private record Member(String origin, String org, String migration, String request) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public int closeConnected(long applied) {
        var members = db.sql("""
 select o.origin_id,b.legacy_org_id,b.migration_id,q.request_id
 from member_origin o join transfer_request q using(origin_id)
 join migration_member m on m.member_id=q.member_id and m.origin_id=o.origin_id
 join migration b on b.migration_id=m.migration_id
 where o.user_id is not null and o.is_first_login_pending and o.terminated_at is null
 and q.purpose='ACCOUNT' and q.status='STORED' and q.result_ref=o.user_id
 and exists(select from tenant_state where singleton_id=1 and applied_no=? and status='ENDED')
 and exists(select from migration_member x join migration y using(migration_id) where x.origin_id=o.origin_id
 and y.is_current and y.status='VERIFIED' and y.revoked_at is null and x.status not in ('ENDED','COMPLETED'))
 and not exists(select from transfer_request r where r.origin_id=o.origin_id
 and ((r.purpose in ('PASS','WALLET','RENTAL','CORRECTION') and r.first_sent_at is not null)
 or (r.purpose='MEMBER_CLOSE' and r.status<>'REJECTED') or (r.purpose='ACCOUNT' and r.status not in ('STORED','REJECTED','ENDED'))))
 order by o.origin_id,q.request_id for update of o
 """)
                .param(applied)
                .query((r, i) -> new Member(r.getString(1), r.getString(2), r.getString(3), r.getString(4)))
                .list();
        Set<String> closed = new HashSet<>();
        for (var member : members) {
            String deadline = environment.getProperty("moduta.migration.guidance-expiry." + member.org, "");
            OffsetDateTime parsed = null;
            try {
                if (!deadline.isBlank()) parsed = OffsetDateTime.parse(deadline);
            } catch (java.time.format.DateTimeParseException ignored) {
                log.warn("안내 기한 형식 확인 필요 기관={}", member.org);
            }
            if (parsed != null) {
                db.sql("""
 insert into guidance_list(legacy_org_id,migration_ref,end_applied_no,list_version,total_count,request_key,expires_at)
 select ?,?,?,1,0,?,cast(? as timestamptz) where cast(? as timestamptz)>clock_timestamp()
 on conflict(legacy_org_id,migration_ref) do nothing
 """)
                        .params(
                                member.org,
                                member.migration,
                                applied,
                                numbers.nextUuid().toString(),
                                parsed,
                                parsed)
                        .update();
            }
            var version = db.sql("""
 select list_version from guidance_list where legacy_org_id=? and migration_ref=? and end_applied_no=?
 and expires_at>clock_timestamp() and verified_at is null for update
 """)
                    .params(member.org, member.migration, applied)
                    .query(Long.class)
                    .optional();
            if (version.isEmpty()) version = renew(member, applied);
            if (version.isEmpty()) {
                log.warn("안내 기한 미확정, 설정 후 재확인 기관={}", member.org);
                return -1;
            }
            int added = db.sql(
                            "insert into guidance_member(legacy_org_id,migration_ref,list_version,account_request_id) values(?,?,?,?) on conflict do nothing")
                    .params(member.org, member.migration, version.get(), member.request)
                    .update();
            if (added == 1)
                db.sql("update guidance_list set total_count=total_count+1 where legacy_org_id=? and migration_ref=?")
                        .params(member.org, member.migration)
                        .update();
            closed.add(member.origin);
        }
        for (String origin : closed) EndMemberRecords.end(db, origin, "TENANT_ENDED");
        return closed.size();
    }

    public long count(String org, String migration) {
        return db.sql("""
 select count(distinct m.origin_id) from migration_member m join migration b using(migration_id)
 where b.legacy_org_id=? and b.migration_id=? and m.status='ENDED' and m.end_reason='TENANT_ENDED'
 """).params(org, migration).query(Long.class).single();
    }

    private java.util.Optional<Long> renew(Member m, long applied) {
        var old = db.sql("select list_version from guidance_list where legacy_org_id=? and migration_ref=? for update")
                .params(m.org, m.migration)
                .query(Long.class)
                .optional();
        if (old.isEmpty()) return old;
        String approval = environment.getProperty(
                "moduta.migration.guidance-renewal." + m.org + "." + m.migration + "." + old.get() + "." + applied, "");
        if (approval.isBlank()) return java.util.Optional.empty();
        OffsetDateTime expiry;
        try {
            expiry = OffsetDateTime.parse(approval);
        } catch (java.time.format.DateTimeParseException e) {
            return java.util.Optional.empty();
        }
        if (!db.sql("select cast(? as timestamptz)>clock_timestamp()")
                .param(expiry)
                .query(Boolean.class)
                .single()) return java.util.Optional.empty();
        // The approval covers the old version and target end number. Keep all prior guidance references.
        var previous = db.sql(
                        "delete from guidance_member where legacy_org_id=? and migration_ref=? and list_version=? returning account_request_id")
                .params(m.org, m.migration, old.get())
                .query(String.class)
                .list();
        long version = db.sql("""
update guidance_list set list_version=list_version+1,request_key=?,end_applied_no=?,expires_at=?,verified_at=null,total_count=?,updated_at=clock_timestamp()
where legacy_org_id=? and migration_ref=? and list_version=? and cast(? as timestamptz)>clock_timestamp()
returning list_version
""")
                .params(
                        numbers.nextUuid().toString(),
                        applied,
                        expiry,
                        previous.size(),
                        m.org,
                        m.migration,
                        old.get(),
                        expiry)
                .query(Long.class)
                .single();
        for (var request : previous)
            db.sql(
                            "insert into guidance_member(legacy_org_id,migration_ref,list_version,account_request_id) values(?,?,?,?)")
                    .params(m.org, m.migration, version, request)
                    .update();
        return java.util.Optional.of(version);
    }
}
