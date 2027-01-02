package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.MigrationAccountClient;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-11 누락 회원 종료 */
@lombok.extern.slf4j.Slf4j
@Service
@RequiredArgsConstructor
public class CloseDroppedMembers {
    private final JdbcClient db;
    private final BusinessNumbers numbers;
    private final TransactionTemplate tx;
    private final MigrationAccountClient client;
    private final JsonMapper json;

    private record Drop(
            String member,
            String origin,
            String request,
            String org,
            String source,
            String legacy,
            String seq,
            String reason,
            String registration,
            boolean withdrawal) {}

    public void execute(String migration) {
        var dropped = db.sql("""
 select m.member_id,m.origin_id,coalesce(q.request_id,''),b.legacy_org_id,o.source_system_id,o.legacy_member_id,coalesce(o.issue_seq,''),coalesce((select x.close_reason from transfer_request x where x.origin_id=m.origin_id and x.account_request_id=q.request_id and x.purpose='MEMBER_CLOSE' order by x.first_sent_at desc limit 1),case when t.normalized_data->'values'->>'closeReason'='REVOKED' and exists(select from migration prev join tenant_state s on s.singleton_id=1 where prev.migration_id=b.previous_id and prev.phase='FINAL' and s.service_opened_at<=now()) then 'POST_OPEN_REVOKED' else t.normalized_data->'values'->>'closeReason' end),coalesce(original.migration_id,''),t.normalized_data->'values'->>'closeReason' ='REVOKED' and exists(select from migration prev where prev.migration_id=b.previous_id and prev.phase='FINAL')
 from migration b join migration_file f on f.migration_id=b.migration_id and f.kind='DROPPED' join temporary_record t on t.file_id=f.file_id
 join migration_member m on m.migration_id=b.previous_id join member_origin o on o.origin_id=m.origin_id
 left join lateral (select request_id,member_id from transfer_request where origin_id=m.origin_id and purpose='ACCOUNT' and first_sent_at is not null order by (status='STORED') desc, first_sent_at desc,request_id limit 1) q on true
 left join migration_member original on original.member_id=q.member_id and original.origin_id=o.origin_id
 where b.migration_id=? and b.phase='FINAL' and b.status='VERIFIED' and b.is_current and b.revoked_at is null and o.terminated_at is null
 and o.source_system_id=t.normalized_data->'owner'->>'sourceSystemId' and o.legacy_member_id=t.normalized_data->'owner'->>'legacyMemberId'
 and o.issue_seq is not distinct from (t.normalized_data->'owner'->>'issueSeq')
 union all
 select x.member_id,x.origin_id,q.request_id,b.legacy_org_id,o.source_system_id,o.legacy_member_id,coalesce(o.issue_seq,''),x.close_reason,original.migration_id,m.transfer_refused_at is not null
 from transfer_request x join transfer_request q on q.request_id=x.account_request_id and q.origin_id=x.origin_id
 join member_origin o on o.origin_id=x.origin_id join migration_member original on original.member_id=q.member_id
 join migration_member m on m.member_id=x.member_id join migration prior on prior.migration_id=m.migration_id
 join migration b on b.legacy_org_id=prior.legacy_org_id
 where b.migration_id=? and b.is_current and b.status='VERIFIED' and b.phase='FINAL' and b.revoked_at is null
 and x.purpose='MEMBER_CLOSE' and (x.status='PROCESSING' or (x.status='HELD' and x.reason_code='ITG_ACCOUNT_DEFERRED'))
 and (o.terminated_at is not null or m.migration_id is distinct from b.previous_id)
 and not exists(select from migration_member active where active.migration_id=b.migration_id and active.origin_id=x.origin_id and active.status<>'ENDED')
 order by 1
 """)
                .params(migration, migration)
                .query((r, i) -> new Drop(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7),
                        r.getString(8),
                        r.getString(9),
                        r.getBoolean(10)))
                .list();
        for (var d : dropped) {
            try {
                close(migration, d);
            } catch (RuntimeException ex) {
                log.warn("종료 요청 재확인 필요 판={} 유형={}", migration, ex.getClass().getSimpleName());
            }
        }
    }

    private void close(String migration, Drop d) {
        if (!db.sql(
                        "select exists(select from migration b join tenant_state s on s.singleton_id=1 where b.migration_id=? and b.is_current and b.status='VERIFIED' and b.revoked_at is null and s.status in ('READY','ACTIVE'))")
                .param(migration)
                .query(Boolean.class)
                .single()) return;
        if (d.request.isEmpty()) {
            tx.executeWithoutResult(t -> {
                if (!db.sql(
                                "select exists(select from transfer_request where origin_id=? and purpose='ACCOUNT' and first_sent_at is not null)")
                        .param(d.origin)
                        .query(Boolean.class)
                        .single()) end(d);
            });
            return;
        }
        if (d.registration.isBlank()) throw new IllegalStateException("최초 등록 이관 번호 누락");
        var body = json.createObjectNode().put("legacyOrgId", d.org).put("migrationRef", d.registration);
        var row = body.putArray("members")
                .addObject()
                .put("accountRequestId", d.request)
                .put("sourceSystemId", d.source)
                .put("legacyMemberId", d.legacy)
                .put("closeReason", d.reason);
        if (!d.seq.isEmpty()) row.put("issueSeq", d.seq);
        String hash = ReceiveAssets.digest(json.writeValueAsBytes(body));
        tx.executeWithoutResult(ignored -> {
            db.sql("""
 insert into transfer_request(request_id,member_id,origin_id,account_request_id,purpose,request_hash,status,first_sent_at,attempt_no,close_reason)
 values(?,?,?,?,'MEMBER_CLOSE',?,'PROCESSING',clock_timestamp(),1,?) on conflict do nothing
 """)
                    .params(numbers.nextUuid().toString(), d.member, d.origin, d.request, hash, d.reason)
                    .update();
            if (d.withdrawal) end(d);
        });
        db.sql(
                        "update transfer_request set status='PROCESSING',reason_code=null,responded_at=null,attempt_no=attempt_no+1 where origin_id=? and purpose='MEMBER_CLOSE' and request_hash=? and status='HELD' and reason_code='ITG_ACCOUNT_DEFERRED'")
                .params(d.origin, hash)
                .update();
        var active = db.sql(
                        "select request_id from transfer_request where origin_id=? and purpose='MEMBER_CLOSE' and request_hash=? and status='PROCESSING'")
                .params(d.origin, hash)
                .query(String.class)
                .optional();
        if (active.isEmpty()) return;
        var response = client.close(body).path("data").path("members");
        if (!response.isArray() || response.size() != 1) return;
        var answer = response.get(0);
        if (!d.request.equals(answer.path("accountRequestId").asString(""))
                || !d.source.equals(answer.path("sourceSystemId").asString(""))
                || !d.legacy.equals(answer.path("legacyMemberId").asString(""))
                || !d.seq.equals(answer.path("issueSeq").asString(""))) return;
        tx.executeWithoutResult(t -> {
            String type = answer.path("closeType").asString("");
            String outcome = answer.path("result").asString("");
            if (outcome.equals("HELD")
                    && "WITHDRAWING".equals(answer.path("reason").asString(""))) {
                db.sql(
                                "update transfer_request set status='HELD',responded_at=clock_timestamp(),reason_code='ITG_ACCOUNT_DEFERRED' where request_id=? and status='PROCESSING'")
                        .param(active.get())
                        .update();
                return;
            }
            if (outcome.equals("CLOSED")
                    && Set.of("ACCOUNT_PURGED", "LINK_CLOSED", "REQUEST_CLOSED").contains(type)) {
                var closedAt =
                        java.time.OffsetDateTime.parse(answer.path("closedAt").asString(""));
                if (db.sql(
                                        "update transfer_request set status='STORED',responded_at=clock_timestamp(),finalized_at=?,close_type=? where request_id=? and status='PROCESSING'")
                                .params(closedAt, type, active.get())
                                .update()
                        == 1) end(d);
            } else if (outcome.equals("REJECTED")
                    && d.reason.equals("POST_OPEN_REVOKED")
                    && "NOT_FIRST_LOGIN_PENDING".equals(answer.path("reason").asString(""))) {
                if (db.sql(
                                        "update transfer_request set status='REJECTED',reason_code='ITG_TRANSFER_BLOCKED',responded_at=clock_timestamp(),finalized_at=clock_timestamp() where request_id=? and status='PROCESSING'")
                                .param(active.get())
                                .update()
                        == 1) end(d);
            } else if (outcome.equals("REJECTED")
                    && Set.of("REF_MISMATCH", "NOT_FOUND")
                            .contains(answer.path("reason").asString("")))
                db.sql(
                                "update transfer_request set status='HELD',responded_at=clock_timestamp(),reason_code='ITG_MEMBER_CLOSE_REJECTED' where request_id=? and status='PROCESSING'")
                        .param(active.get())
                        .update();
        });
    }

    private void end(Drop d) {
        EndMemberRecords.end(db, d.origin, d.withdrawal ? "WITHDRAWN" : "MEMBER_CLOSED", d.withdrawal);
    }
}
