package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.MigrationAccountClient;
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

    record Check(String request, String origin, String key, JsonNode original, OffsetDateTime version) {}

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
 select coalesce(user_id,''),updated_at,coalesce(clock_timestamp()>=member_deadline(o.origin_id,service_opened_at),false),is_first_login_pending is false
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
                        "select request_id from transfer_request where origin_id=? and purpose='ACCOUNT' and first_sent_at is not null order by (status not in ('REJECTED','ENDED')) desc,first_sent_at desc,request_id desc limit 1")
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

        if (oneYear(origin)) return closeExpired(origin, ids.getFirst());
        return verify(ids.getFirst(), null);
    }

    // D-ITG-59: 본인 조회 때마다 누락 번호와 기존 대기 번호를 합친다.
    public void executeForUser(String user) {
        Set<String> ids = new LinkedHashSet<>();
        try {
            var data = client.requests(user).path("data");
            if (!user.equals(data.path("userId").asString(""))
                    || !permission.region().equals(data.path("tenantId").asString(""))
                    || !data.path("accountRequestIds").isArray()) return;
            for (var id : data.path("accountRequestIds"))
                if (id.isString() && !id.asString().isBlank()) ids.add(id.asString());
        } catch (org.springframework.web.client.RestClientException
                | com.moduta.common.core.error.RemoteCallException e) {
            return;
        }
        ids.addAll(db.sql("""
select q.request_id from transfer_request q join member_origin o using(origin_id)
where o.user_id=? and o.is_first_login_pending and q.purpose='ACCOUNT' and q.first_sent_at is not null
""").param(user).query(String.class).list());
        if (ids.isEmpty()) return;
        Map<JsonNode, List<String>> groups = new LinkedHashMap<>();
        for (var candidate : lookup(ids, "", false)
                .query((r, i) ->
                        new Lookup(r.getString(1), json.readTree(r.getString(3)).path(0)))
                .list()) {
            var head = candidate.header;
            if (head.size() != 6
                    || List.of(
                                    "legacyOrgId",
                                    "migrationRef",
                                    "serviceName",
                                    "closureRef",
                                    "closureConfirmedAt",
                                    "sourceVersion")
                            .stream()
                            .anyMatch(k -> !head.path(k).isString()
                                    || head.path(k).asString().isBlank())) continue;
            groups.computeIfAbsent(head, k -> new ArrayList<>()).add(candidate.id);
        }
        groups.forEach((header, requests) -> {
            for (int start = 0; start < requests.size(); start += 500) {
                var batch = requests.subList(start, Math.min(start + 500, requests.size()));
                recheck(user, header, batch);
            }
        });
    }

    private record Lookup(String id, JsonNode header) {}

    private JdbcClient.StatementSpec lookup(Collection<String> ids, String suffix, boolean claimed) {
        return db.sql("""
select q.request_id,o.origin_id,r.request_data::text,o.updated_at
from transfer_request q join member_origin o using(origin_id)
join migration_member m on m.member_id=q.member_id and m.origin_id=o.origin_id
join migration b on b.migration_id=m.migration_id
join temporary_record r on r.member_id=m.member_id and r.request_id=q.request_id
join tenant_state s on s.singleton_id=1
where q.request_id in (:ids) and q.purpose='ACCOUNT' and q.first_sent_at is not null
and q.status in ('STORED','HELD','UNKNOWN','PROCESSING')
and not (s.status='PAUSED' and q.status='PROCESSING')
and (:claimed or q.account_check_until is null or q.account_check_until<=now())
and o.terminated_at is null and o.is_first_login_pending is not false
and s.status in ('READY','ACTIVE','PAUSED') and jsonb_exists(s.scope_org_ids,b.legacy_org_id)
and b.status='VERIFIED' and b.revoked_at is null
and exists(select from migration_member a join migration v using(migration_id) where a.origin_id=o.origin_id
 and v.legacy_org_id=b.legacy_org_id and v.is_current and v.status='VERIFIED' and v.revoked_at is null
 and a.status not in ('ENDED','COMPLETED') and a.transfer_refused_at is null)
and not exists(select from migration_member h where h.origin_id=o.origin_id and (h.transfer_refused_at is not null or h.hold_reason in ('ITG_NAME_MISMATCH','ITG_BIRTH_DATE_MISMATCH')))
and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE' and x.status<>'REJECTED')
and jsonb_typeof(r.request_data->1->'accountRequestId')='string'
and jsonb_typeof(r.request_data->1->'memberDataRef')='string'
and jsonb_typeof(r.request_data->1->'sourceSystemId')='string'
and jsonb_typeof(r.request_data->1->'legacyMemberId')='string'
and r.request_data->0->>'legacyOrgId'=b.legacy_org_id and r.request_data->0->>'migrationRef'=b.migration_id
and r.request_data->0->>'sourceVersion'=b.source_version
and r.request_data->1->>'accountRequestId'=q.request_id and r.request_data->1->>'sourceSystemId'=o.source_system_id
and r.request_data->1->>'legacyMemberId'=o.legacy_member_id and (r.request_data->1->>'issueSeq') is not distinct from o.issue_seq
and r.request_data->1->>'memberDataRef'=r.account_ref and (r.account_ref not like 's3://%' or split_part(r.account_ref,'/',4)=:region)
order by o.origin_id,q.request_id
""" + suffix).param("claimed", claimed).param("ids", ids).param("region", permission.region());
    }

    private void recheck(String user, JsonNode header, List<String> ids) {
        String key = numbers.nextUuid().toString();
        var checks = Objects.requireNonNull(tx.execute(t -> {
            var rows = lookup(ids, " for update of o,q,m for share of b,r,s", false)
                    .query((rs, i) -> new Check(
                            rs.getString(1),
                            rs.getString(2),
                            key,
                            json.readTree(rs.getString(3)),
                            rs.getObject(4, OffsetDateTime.class)))
                    .list()
                    .stream()
                    .filter(c -> header.equals(c.original.path(0)))
                    .toList();
            if (!rows.isEmpty())
                db.sql("""
update transfer_request set account_check_until=clock_timestamp()+interval '5 minutes',batch_key=:key,
waiting_retry_at=null,waiting_retry_hash=null,waiting_retry_count=0 where request_id in (:ids)
""")
                        .param("key", key)
                        .param("ids", rows.stream().map(Check::request).toList())
                        .update();
            return rows;
        }));
        if (checks.isEmpty()) return;
        try {
            var body = json.createObjectNode();
            header.properties().forEach(e -> body.set(e.getKey(), e.getValue()));
            var members = body.putArray("members");
            checks.forEach(c -> members.add(c.original.path(1)));
            var reply = client.members(key, body).path("data").path("members");
            if (!reply.isArray()) return;
            Map<String, JsonNode> byRequest = new HashMap<>();
            for (var row : reply)
                if (row.path("accountRequestId").isString())
                    byRequest.merge(row.path("accountRequestId").asString(), row, (a, b) -> json.nullNode());
            for (var c : checks) {
                var row = byRequest.get(c.request);
                if (row == null
                        || !row.isObject()
                        || !matches(c, row)
                        || !row.path("result").isString()
                        || (row.hasNonNull("userId")
                                && !user.equals(row.path("userId").asString("")))) continue;
                try {
                    tx.executeWithoutResult(t -> {
                        var original = lookup(List.of(c.request), " for update of o,q,m for share of b,r,s", true)
                                .query((r, i) -> json.readTree(r.getString(3)))
                                .optional();
                        if (original.filter(c.original::equals).isPresent()) finish(c, row, user);
                    });
                } catch (java.time.DateTimeException | org.springframework.dao.DataIntegrityViolationException e) {
                    // 잘못된 회원 결과만 보류한다.
                }
            }
        } catch (org.springframework.web.client.RestClientException
                | com.moduta.common.core.error.RemoteCallException e) {
            // 다음 조회는 새 확인 요청이다.
        } finally {
            db.sql("update transfer_request set account_check_until=null where batch_key=? and purpose='ACCOUNT'")
                    .param(key)
                    .update();
        }
    }

    private boolean matches(Check c, JsonNode row) {
        for (String field : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq"))
            if (!row.path(field)
                    .asString("")
                    .equals(c.original.path(1).path(field).asString(""))) return false;
        return true;
    }

    private Result verify(String request, @Nullable String user) {
        var claim = Objects.requireNonNull(tx.execute(t -> claim(request, user)));
        if (claim.isEmpty()) return Result.DEFERRED;
        var c = claim.get();
        try {
            return fetchResult(c, user, false);
        } finally {
            db.sql("update transfer_request set account_check_until=null where request_id=? and batch_key=?")
                    .params(c.request, c.key)
                    .update();
        }
    }

    private Result fetchResult(Check c, @Nullable String user, boolean linkOnly) {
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
        if (linkOnly && !Set.of("LINKED", "CREATED").contains(row.path("result").asString(""))) return Result.DEFERRED;
        if (!matches(c, row)) return Result.DEFERRED;
        return Objects.requireNonNull(tx.execute(t -> finish(c, row, user)));
    }

    private Optional<Check> claim(String request, @Nullable String user) {
        var origin = db.sql(
                        "select origin_id from transfer_request where request_id=? and purpose='ACCOUNT' and first_sent_at is not null and status in ('STORED','HELD','REJECTED','UNKNOWN','PROCESSING')")
                .param(request)
                .query(String.class)
                .optional();
        if (origin.isEmpty()) return Optional.empty();
        var state = lock(origin.get());
        if (state.isEmpty() || state.get().linked || (user == null && !state.get().expired)) return Optional.empty();
        if (user == null && conflict(origin.get(), request)) return Optional.empty();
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
        if (user == null)
            db.sql(
                            "update member_origin set purge_check_started_at=coalesce(purge_check_started_at,clock_timestamp()),purge_login_verified=false where origin_id=?")
                    .param(origin.get())
                    .update();
        return Optional.of(new Check(
                request, origin.get(), key, original, lock(origin.get()).orElseThrow().version));
    }

    Result finish(Check c, JsonNode row, @Nullable String user) {
        var current = lock(c.origin);
        if (current.isEmpty()
                || current.get().linked
                || !current.get().version.isEqual(c.version)
                || !db.sql("select exists(select from transfer_request where request_id=? and batch_key=?)")
                        .params(c.request, c.key)
                        .query(Boolean.class)
                        .single()) return Result.PRESERVED;
        accepted(c, row);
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
            boolean direct = at.isBlank()
                    && !row.hasNonNull("firstLoginCompletedAt")
                    && status.equals("LINKED")
                    && db.sql("select not was_first_login_pending from member_origin where origin_id=?")
                            .param(c.origin)
                            .query(Boolean.class)
                            .single();
            if (at.isBlank() && !direct) return Result.DEFERRED;
            var completed = direct ? null : OffsetDateTime.parse(at);
            int saved = db.sql("""
 update member_origin o set user_id=?,is_first_login_pending=false,first_login_completed_at=?,first_login_confirmed_at=case when ? then null else clock_timestamp() end,first_login_source=case when ? then null else 'RECHECK' end,login_checked_at=clock_timestamp(),purge_login_verified=false
 where origin_id=? and exists(select from tenant_state where singleton_id=1 and (service_opened_at is null or ? or cast(? as timestamptz)<member_deadline(o.origin_id,service_opened_at)))
 """)
                    .param(linked)
                    .param(completed)
                    .param(direct)
                    .param(direct)
                    .param(c.origin)
                    .param(direct)
                    .param(completed)
                    .update();
            if (saved == 0) return Result.DEFERRED;
            db.sql(
                            "update transfer_request set status='STORED',result_ref=?,account_result=?,reason_code=null,responded_at=clock_timestamp(),finalized_at=coalesce(finalized_at,clock_timestamp()) where request_id=?")
                    .params(linked, status, c.request)
                    .update();
            db.sql(
                            "update migration_member set status='KEEPING',hold_reason=null where origin_id=? and (status='REGISTERING' or (status='HELD' and hold_reason in ('ITG_PASS_REQUIRED','ITG_ACCOUNT_DEFERRED','ITG_ACCOUNT_REPLY_MISSING')))")
                    .param(c.origin)
                    .update();
            return Result.LINKED;
        }
        if (status.equals("CLOSED")
                && reason.equals("WITHDRAWN")
                && !row.hasNonNull("userId")
                && !row.hasNonNull("firstLoginCompletedAt")) {
            EndMemberRecords.end(db, c.origin, "WITHDRAWN");
            return Result.EXPIRED;
        }
        if (user != null || !current.get().expired || !linked.isEmpty() || row.hasNonNull("firstLoginCompletedAt"))
            return Result.DEFERRED;
        if (!status.equals("CLOSED") || !reason.equals("MIGRATION_CLOSED")) return Result.DEFERRED;
        return conflict(c.origin, c.request) ? Result.DEFERRED : expire(c.origin);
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

    private boolean oneYear(String origin) {
        return db.sql(
                        "select member_deadline(?,service_opened_at)=service_opened_at+interval '1 year' from tenant_state where singleton_id=1")
                .param(origin)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    private Result closeExpired(String origin, String request) {
        var claimed = Objects.requireNonNull(tx.execute(t -> claim(request, null)));
        if (claimed.isEmpty()) return Result.DEFERRED;
        var c = claimed.get();
        try {
            var header = c.original.path(0);
            var member = c.original.path(1);
            var body = json.createObjectNode();
            for (String k : List.of("legacyOrgId", "migrationRef")) {
                if (header.path(k).asString("").isBlank()) return Result.DEFERRED;
                body.set(k, header.path(k));
            }
            var row = body.putArray("members").addObject().put("closeReason", "RETENTION_EXPIRED");
            for (String k : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq")) {
                if (!member.hasNonNull(k) && k.equals("issueSeq")) continue;
                if (member.path(k).asString("").isBlank()) return Result.DEFERRED;
                row.set(k, member.path(k));
            }
            var replies = client.close(body).path("data").path("members");
            if (!replies.isArray() || replies.size() != 1) return Result.DEFERRED;
            var reply = replies.path(0);
            for (String k : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq"))
                if (!row.path(k).asString("").equals(reply.path(k).asString(""))) return Result.DEFERRED;
            if ("REJECTED".equals(reply.path("result").asString(""))
                    && "NOT_FIRST_LOGIN_PENDING".equals(reply.path("reason").asString("")))
                return fetchResult(c, null, true);
            if (!"CLOSED".equals(reply.path("result").asString(""))
                    || !Set.of("ACCOUNT_PURGED", "LINK_CLOSED", "REQUEST_CLOSED")
                            .contains(reply.path("closeType").asString(""))) return Result.DEFERRED;
            var closedAt = OffsetDateTime.parse(reply.path("closedAt").asString());
            return Objects.requireNonNull(tx.execute(t -> {
                var current = lock(origin);
                if (current.isEmpty()
                        || current.get().linked
                        || !current.get().expired
                        || !current.get().version.isEqual(c.version)
                        || conflict(origin, request)
                        || !oneYear(origin)) return Result.PRESERVED;
                if (!db.sql("""
select exists(select from transfer_request q join tenant_state s on s.singleton_id=1 where q.request_id=? and q.batch_key=?
 and cast(? as timestamptz) between member_deadline(q.origin_id,s.service_opened_at) and clock_timestamp()
 and not exists(select from transfer_request x where x.origin_id=q.origin_id and x.purpose='ACCOUNT' and x.first_sent_at>q.first_sent_at))
""")
                        .params(request, c.key, closedAt)
                        .query(Boolean.class)
                        .single()) return Result.DEFERRED;
                return expire(origin);
            }));
        } finally {
            db.sql("update transfer_request set account_check_until=null where request_id=? and batch_key=?")
                    .params(request, c.key)
                    .update();
        }
    }

    private boolean conflict(String origin, String request) {
        return db.sql(
                        "select exists(select from transfer_request where origin_id=? and purpose='ACCOUNT' and request_id<>? and first_sent_at is not null and status<>'REJECTED')")
                .params(origin, request)
                .query(Boolean.class)
                .single();
    }

    void accepted(Check c, JsonNode row) {
        if (!row.hasNonNull("firstAcceptedAt")) return;
        var at = OffsetDateTime.parse(row.path("firstAcceptedAt").asString());
        db.sql(
                        "update transfer_request set account_received_at=? where request_id=? and batch_key=? and account_received_at is null and cast(? as timestamptz)<=clock_timestamp()")
                .params(at, c.request, c.key, at)
                .update();
    }
}
