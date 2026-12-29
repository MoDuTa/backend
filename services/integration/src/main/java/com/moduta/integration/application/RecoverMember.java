package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.MigrationAccountClient;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-15. 기한 전 본인 조회와 기한이 지난 파기 대조는 별개로 실행한다. */
@Service
@RequiredArgsConstructor
public class RecoverMember {
    private final MigrationAccountClient client;
    private final AssetPermission permission;
    private final BusinessNumbers numbers;
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    private record Check(String request, String origin, String key, JsonNode original, OffsetDateTime version) {}

    private record Context(String user, OffsetDateTime version, boolean expired, boolean linked) {}

    public enum Result {
        PRESERVED,
        DEFERRED,
        EXPIRED,
        LINKED,
        IGNORED
    }

    private Optional<Context> lock(String origin) {
        return db.sql("""
 select coalesce(user_id,''),updated_at,coalesce(clock_timestamp()>=service_opened_at+interval '3 years',false),is_first_login_pending is false
 from member_origin o cross join (select service_opened_at from tenant_state where singleton_id=1 and status<>'ENDED') t
 where o.origin_id=? and terminated_at is null and exists(select from migration_member m where m.origin_id=o.origin_id and m.status not in ('ENDED','COMPLETED'))
 and not exists(select from transfer_request q where q.origin_id=o.origin_id and q.purpose='MEMBER_CLOSE' and q.status<>'REJECTED')
 for update of o
 """)
                .param(origin)
                .query((r, i) -> new Context(
                        r.getString(1), r.getObject(2, OffsetDateTime.class), r.getBoolean(3), r.getBoolean(4)))
                .optional();
    }

    public Result execute(String origin) {
        var state = Objects.requireNonNull(tx.execute(t -> lock(origin)));
        if (state.isEmpty() || !state.get().expired || state.get().linked) return Result.PRESERVED;
        var ids = db.sql(
                        "select request_id from transfer_request where origin_id=? and purpose='ACCOUNT' and first_sent_at is not null order by first_sent_at desc")
                .param(origin)
                .query(String.class)
                .list();
        if (ids.isEmpty())
            return Objects.requireNonNull(tx.execute(t -> {
                var current = lock(origin);
                if (current.isEmpty()
                        || current.get().linked
                        || !current.get().expired
                        || !current.get().user.isBlank()
                        || db.sql(
                                        "select exists(select from transfer_request where origin_id=? and first_sent_at is not null)")
                                .param(origin)
                                .query(Boolean.class)
                                .single()) return Result.DEFERRED;
                return expire(origin);
            }));
        if (ids.size() != 1) return Result.DEFERRED;
        return verify(ids.getFirst(), null);
    }

    public void executeForUser(String user) {
        var data = client.requests(user).path("data");
        if (!user.equals(data.path("userId").asString(""))
                || !permission.region().equals(data.path("tenantId").asString(""))
                || !data.path("accountRequestIds").isArray()) throw new IllegalStateException("회원 요청 대조 불일치");
        Set<String> ids = new LinkedHashSet<>();
        for (var id : data.path("accountRequestIds"))
            if (id.isString() && !id.asString().isBlank()) ids.add(id.asString());
        for (var id : ids) verify(id, user);
    }

    private Result verify(String request, @Nullable String user) {
        return verify(request, user, false);
    }

    // 가장 최근의 해당 그룹 점검일과 마지막 정상 대조를 비교하므로 재기동 때 빠진 그룹도 찾는다.
    public List<String> dueWaiting(LocalDate day) {
        return db.sql("""
 with due as (
 select q.request_id,q.origin_id,q.finalized_at,q.waiting_checked_at,
 cast(:day as date)-mod(mod(hashtext(q.request_id)::bigint,7)*(-1)+14+(cast(:day as date)-date '1970-01-01'),7)::int as due_day
 from transfer_request q where q.purpose='ACCOUNT' and q.status='STORED' and q.account_result='WAITING'
 and (q.account_check_until is null or q.account_check_until<=now())
 )
 select d.request_id from due d join member_origin o using(origin_id)
 join tenant_state s on s.singleton_id=1
 where d.finalized_at+interval '24 hours'<=least(now(),(d.due_day+time '02:30') at time zone 'Asia/Seoul')
 and (d.waiting_checked_at is null or (d.waiting_checked_at at time zone 'Asia/Seoul')::date<d.due_day)
 and o.terminated_at is null and o.user_id is null and o.is_first_login_pending is true
 and s.status in ('READY','ACTIVE') and (s.service_opened_at is null or now()<s.service_opened_at+interval '3 years')
 and not coalesce(s.scheduled_status in ('PAUSED','ENDED') and s.scheduled_at<=now(),false)
 and exists(select from migration_member m join migration b using(migration_id)
 where m.origin_id=o.origin_id and b.is_current and b.revoked_at is null and b.status='VERIFIED'
 and m.status in ('KEEPING','WAITING') and m.transfer_refused_at is null)
 and not exists(select from migration_member h where h.origin_id=o.origin_id and (h.status='HELD' or h.transfer_refused_at is not null))
 and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE')
 order by d.due_day,d.request_id
 """).param("day", day).query(String.class).list();
    }

    public Result checkWaiting(String id) {
        return verify(id, null, true);
    }

    private Result verify(String request, @Nullable String user, boolean daily) {
        var claim = Objects.requireNonNull(tx.execute(t -> claim(request, user, daily)));
        if (claim.isEmpty()) return Result.DEFERRED;
        var c = claim.get();
        try {
            return fetchResult(c, user, daily);
        } finally {
            db.sql("update transfer_request set account_check_until=null where request_id=? and batch_key=?")
                    .params(c.request, c.key)
                    .update();
        }
    }

    private Result fetchResult(Check c, @Nullable String user, boolean daily) {
        var body = json.createObjectNode();
        c.original.path(0).properties().forEach(e -> body.set(e.getKey(), e.getValue()));
        body.putArray("members").add(c.original.path(1));
        JsonNode reply;
        try {
            reply = client.members(c.key, body).path("data").path("members");
        } catch (org.springframework.web.client.RestClientException
                | com.moduta.common.core.error.RemoteCallException e) {
            return Result.DEFERRED;
        }
        if (!reply.isArray() || reply.size() != 1) return Result.DEFERRED;
        var row = reply.path(0);
        for (String field : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq"))
            if (!row.path(field)
                    .asString("")
                    .equals(c.original.path(1).path(field).asString(""))) return Result.DEFERRED;
        return Objects.requireNonNull(tx.execute(t -> {
            var result = finish(c, row, user);
            if (daily
                    && (result == Result.LINKED
                            || "WAITING".equals(row.path("result").asString(""))
                            || "HELD".equals(row.path("result").asString("")))) {
                db.sql(
                                "update transfer_request set waiting_checked_at=clock_timestamp() where request_id=? and batch_key=?")
                        .params(c.request, c.key)
                        .update();
            }
            return result;
        }));
    }

    private Optional<Check> claim(String request, @Nullable String user, boolean daily) {
        var origin = db.sql(
                        "select origin_id from transfer_request where request_id=? and purpose='ACCOUNT' and first_sent_at is not null and status in ('STORED','HELD','REJECTED','UNKNOWN','PROCESSING')")
                .param(request)
                .query(String.class)
                .optional();
        if (origin.isEmpty()) return Optional.empty();
        var state = lock(origin.get());
        if (state.isEmpty() || state.get().linked || (user == null && !daily && !state.get().expired))
            return Optional.empty();
        if (daily
                && (state.get().expired
                        || !state.get().user.isEmpty()
                        || !db.sql("""
 select exists(select from tenant_state t join member_origin o on o.origin_id=? join transfer_request q using(origin_id)
 where t.status in ('READY','ACTIVE') and o.is_first_login_pending and q.request_id=? and q.status='STORED' and q.account_result='WAITING'
 and q.finalized_at<=now()-interval '24 hours' and not exists(select from migration_member m where m.origin_id=o.origin_id and (m.status='HELD' or m.transfer_refused_at is not null)))
 """)
                                .params(origin.get(), request)
                                .query(Boolean.class)
                                .single())) return Optional.empty();
        var stored = db.sql(
                        "select request_data::text from temporary_record where request_id=? and request_data is not null")
                .param(request)
                .query(String.class)
                .optional();
        if (stored.isEmpty()) return Optional.empty();
        var original = json.readTree(stored.get());
        if (!original.isArray()
                || original.size() != 2
                || !request.equals(original.path(1).path("accountRequestId").asString(""))) return Optional.empty();
        String key = numbers.nextUuid().toString();
        if (db.sql(
                                "update transfer_request set batch_key=?,account_check_until=clock_timestamp()+interval '5 minutes' where request_id=? and (account_check_until is null or account_check_until<=now())")
                        .params(key, request)
                        .update()
                != 1) return Optional.empty();
        if (user == null && !daily)
            db.sql(
                            "update member_origin set purge_check_started_at=coalesce(purge_check_started_at,clock_timestamp()),purge_login_verified=false where origin_id=?")
                    .param(origin.get())
                    .update();
        return Optional.of(new Check(
                request, origin.get(), key, original, lock(origin.get()).orElseThrow().version));
    }

    private Result finish(Check c, JsonNode row, @Nullable String user) {
        var current = lock(c.origin);
        if (current.isEmpty()
                || current.get().linked
                || !current.get().version.isEqual(c.version)
                || !db.sql("select exists(select from transfer_request where request_id=? and batch_key=?)")
                        .params(c.request, c.key)
                        .query(Boolean.class)
                        .single()) return Result.PRESERVED;
        String status = row.path("result").asString("");
        String reason = row.path("reason").asString("");
        String linked = row.path("userId").asString("");
        if (status.equals("HELD")
                && Set.of("NAME_MISMATCH", "BIRTH_DATE_MISMATCH").contains(reason)
                && linked.isEmpty()) {
            String first = row.path("firstRequestId").asString("");
            if (!first.isBlank()
                    && db.sql(
                                    "select exists(select from transfer_request where request_id=? and origin_id=? and purpose='ACCOUNT' and status='STORED' and account_result in ('WAITING','CREATED','LINKED'))")
                            .params(first, c.origin)
                            .query(Boolean.class)
                            .single()) {
                if (current.get().user.isEmpty())
                    db.sql("update member_origin set is_first_login_pending=null where origin_id=?")
                            .param(c.origin)
                            .update();
                db.sql(
                                "update migration_member set status='HELD',hold_reason=? where origin_id=? and status in ('KEEPING','STAGED','WAITING','REGISTERING')")
                        .params("ITG_" + reason, c.origin)
                        .update();
            }
            return Result.DEFERRED;
        }
        if (Set.of("LINKED", "CREATED").contains(status)
                && !linked.isBlank()
                && row.path("isFirstLoginPending").isBoolean()
                && !row.path("isFirstLoginPending").asBoolean()) {
            if (db.sql(
                            "select exists(select from migration_member where origin_id=? and status='HELD' and hold_reason in ('ITG_NAME_MISMATCH','ITG_BIRTH_DATE_MISMATCH'))")
                    .param(c.origin)
                    .query(Boolean.class)
                    .single()) return Result.DEFERRED;
            if ((user != null && !user.equals(linked))
                    || (user == null && !current.get().user.isBlank() && !linked.equals(current.get().user)))
                return Result.DEFERRED;
            String at = row.path("firstLoginCompletedAt").asString("");
            if (at.isBlank()) return Result.DEFERRED;
            var completed = OffsetDateTime.parse(at);
            int saved =
                    db.sql("""
 update member_origin set user_id=?,is_first_login_pending=false,first_login_completed_at=?,first_login_confirmed_at=clock_timestamp(),first_login_source='RECHECK',login_checked_at=clock_timestamp(),purge_login_verified=false
 where origin_id=? and exists(select from tenant_state where singleton_id=1 and (service_opened_at is null or ?<service_opened_at+interval '3 years'))
 """).params(linked, completed, c.origin, completed).update();
            if (saved == 0) return Result.DEFERRED;
            db.sql(
                            "update transfer_request set status='STORED',result_ref=?,account_result=?,reason_code=null,responded_at=clock_timestamp(),finalized_at=coalesce(finalized_at,clock_timestamp()) where request_id=?")
                    .params(linked, status, c.request)
                    .update();
            db.sql(
                            "update migration_member set status='KEEPING',hold_reason=null where origin_id=? and status='HELD' and hold_reason in ('ITG_PASS_REQUIRED','ITG_ACCOUNT_DEFERRED','ITG_ACCOUNT_REPLY_MISSING')")
                    .param(c.origin)
                    .update();
            return Result.LINKED;
        }
        if (user != null || !current.get().expired || !linked.isEmpty() || row.hasNonNull("firstLoginCompletedAt"))
            return Result.DEFERRED;
        if (!status.equals("CLOSED") || !reason.equals("MIGRATION_CLOSED")) return Result.DEFERRED;
        return expire(c.origin);
    }

    private Result expire(String origin) {
        if (db.sql(
                        "select exists(select from transfer_request where origin_id=? and purpose<>'ACCOUNT' and first_sent_at is not null)")
                .param(origin)
                .query(Boolean.class)
                .single()) return Result.DEFERRED;
        db.sql(
                        "update member_origin set purge_login_verified=true,login_checked_at=clock_timestamp() where origin_id=?")
                .param(origin)
                .update();
        EndMemberRecords.end(db, origin, "RETENTION_EXPIRED");
        return Result.EXPIRED;
    }
}
