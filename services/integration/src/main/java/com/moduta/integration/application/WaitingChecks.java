package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.application.RecoverMember.Check;
import com.moduta.integration.infra.MigrationAccountClient;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Slf4j
public class WaitingChecks {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final MigrationAccountClient client;
    private final RecoverMember recovery;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final AssetPermission permission;
    private static final int LIMIT = 500;

    // 마지막 그룹 점검일을 계산해 기동 때 놓친 날짜부터 보충한다.
    private static final String QUERY = """
 select q.request_id,o.origin_id,o.updated_at,r.request_data::text as original,d.due_day
 from transfer_request q join member_origin o using(origin_id)
 join migration_member m on m.member_id=q.member_id and m.origin_id=o.origin_id
 join migration b on b.migration_id=m.migration_id
 join temporary_record r on r.request_id=q.request_id and r.member_id=m.member_id
 join tenant_state s on s.singleton_id=1
 cross join lateral (select cast(:day as date)-mod(14-mod(hashtext(q.request_id)::bigint,7)
 +(cast(:day as date)-date '1970-01-01'),7)::int as due_day) d
 where q.purpose='ACCOUNT' and q.status='STORED' and q.account_result='WAITING'
 and q.first_sent_at is not null
 and q.finalized_at+interval '24 hours'<=least(now(),(d.due_day+time '02:30') at time zone 'Asia/Seoul')
 and (q.waiting_checked_at is null or (q.waiting_checked_at at time zone 'Asia/Seoul')::date<d.due_day)
 and o.terminated_at is null and o.user_id is null and o.is_first_login_pending is true
 and s.status in ('READY','ACTIVE') and jsonb_exists(s.scope_org_ids,b.legacy_org_id)
 and (s.service_opened_at is null or now()<s.service_opened_at+interval '3 years')
 and not coalesce(s.scheduled_status in ('PAUSED','ENDED') and s.scheduled_at<=now(),false)
 and b.is_current and b.revoked_at is null and b.status='VERIFIED'
 and m.status in ('KEEPING','WAITING') and m.transfer_refused_at is null
 and not exists(select from migration_member h where h.origin_id=o.origin_id and (h.status='HELD' or h.transfer_refused_at is not null))
 and not exists(select from transfer_request x where x.origin_id=o.origin_id and x.purpose='MEMBER_CLOSE')
 and jsonb_typeof(r.request_data)='array'
 and jsonb_typeof(r.request_data->1->'memberDataRef')='string'
 and jsonb_typeof(r.request_data->1->'accountRequestId')='string'
 and jsonb_typeof(r.request_data->1->'sourceSystemId')='string'
 and jsonb_typeof(r.request_data->1->'legacyMemberId')='string'
 and r.request_data->0->>'legacyOrgId'=b.legacy_org_id
 and r.request_data->0->>'migrationRef'=b.migration_id
 and r.request_data->0->>'sourceVersion'=b.source_version
 and r.request_data->1->>'accountRequestId'=q.request_id
 and r.request_data->1->>'sourceSystemId'=o.source_system_id
 and r.request_data->1->>'legacyMemberId'=o.legacy_member_id
 and (r.request_data->1->>'issueSeq') is not distinct from o.issue_seq
 and r.request_data->1->>'memberDataRef'=r.account_ref
 and (r.account_ref not like 's3://%' or split_part(r.account_ref,'/',4)=:region)
 """;
    private static final String FREE = " and (q.account_check_until is null or q.account_check_until<=now()) ";
    private static final String LOCK = " order by o.origin_id for update of o,q,m for share of b,s,r ";

    private record Scope(LocalDate due, JsonNode header) {}

    private record Candidate(String id, Scope scope) {}

    private JdbcClient.StatementSpec query(String suffix, LocalDate day) {
        return db.sql(QUERY + suffix).param("day", day).param("region", permission.region());
    }

    private List<Candidate> candidates(LocalDate day) {
        return query(FREE + " order by d.due_day,q.request_id", day)
                .query((rs, n) -> new Candidate(
                        rs.getString(1),
                        new Scope(
                                rs.getObject(5, LocalDate.class),
                                json.readTree(rs.getString(4)).path(0))))
                .list();
    }

    public List<String> dueWaiting(LocalDate day) {
        return candidates(day).stream().map(Candidate::id).toList();
    }

    public void execute(LocalDate day) {
        Map<Scope, List<String>> groups = new LinkedHashMap<>();
        for (var c : candidates(day)) {
            var header = c.scope.header;
            if (header.size() != 6
                    || List.of(
                                    "legacyOrgId",
                                    "migrationRef",
                                    "serviceName",
                                    "sourceVersion",
                                    "closureRef",
                                    "closureConfirmedAt")
                            .stream()
                            .anyMatch(k -> !header.path(k).isString()
                                    || header.path(k).asString().isBlank())) continue;
            groups.computeIfAbsent(c.scope, k -> new ArrayList<>()).add(c.id);
        }
        groups.forEach((scope, ids) -> {
            for (int i = 0; i < ids.size(); i += LIMIT) {
                try {
                    send(day, scope, ids.subList(i, Math.min(ids.size(), i + LIMIT)));
                } catch (RuntimeException e) {
                    log.warn("가입 대기 묶음 재확인 보류 유형={}", e.getClass().getSimpleName());
                }
            }
        });
    }

    private List<Check> claim(LocalDate day, Scope scope, List<String> ids, String key) {
        var checks = query(FREE + " and q.request_id in (:ids) " + LOCK, day)
                .param("ids", ids)
                .query((rs, n) -> new Check(
                        rs.getString(1),
                        rs.getString(2),
                        key,
                        json.readTree(rs.getString(4)),
                        rs.getObject(3, OffsetDateTime.class)))
                .list()
                .stream()
                .filter(c -> scope.header.equals(c.original().path(0)))
                .toList();
        if (!checks.isEmpty()
                && db.sql(
                                        "update transfer_request set batch_key=:key,account_check_until=clock_timestamp()+interval '5 minutes' where request_id in (:ids)")
                                .param("key", key)
                                .param(
                                        "ids",
                                        checks.stream().map(Check::request).toList())
                                .update()
                        != checks.size()) throw new IllegalStateException("가입 대기 선점 불일치");
        return checks;
    }

    private void send(LocalDate day, Scope scope, List<String> ids) {
        String key = numbers.nextUuid().toString();
        var checks = Objects.requireNonNull(tx.execute(t -> claim(day, scope, ids, key)));
        if (checks.isEmpty()) return;
        try {
            var body = json.createObjectNode();
            scope.header.properties().forEach(e -> body.set(e.getKey(), e.getValue()));
            var members = body.putArray("members");
            checks.forEach(c -> members.add(c.original().path(1)));
            var reply = client.members(key, body).path("data").path("members");
            if (!reply.isArray()) return;
            Map<String, JsonNode> rows = new HashMap<>();
            for (var row : reply)
                if (row.path("accountRequestId").isString())
                    rows.merge(row.path("accountRequestId").asString(), row, (a, b) -> json.nullNode());
            for (var c : checks) {
                var row = rows.get(c.request());
                if (row == null || !matches(c.original().path(1), row)) continue;
                try {
                    tx.executeWithoutResult(t -> save(day, c, row));
                } catch (RuntimeException e) {
                    log.warn("가입 대기 회원 재확인 보류 유형={}", e.getClass().getSimpleName());
                }
            }
        } finally {
            db.sql("update transfer_request set account_check_until=null where batch_key=:key and request_id in (:ids)")
                    .param("key", key)
                    .param("ids", ids)
                    .update();
        }
    }

    private boolean matches(JsonNode original, JsonNode row) {
        for (String field : List.of("sourceSystemId", "legacyMemberId"))
            if (!row.path(field).isString() || !row.path(field).equals(original.path(field))) return false;
        if ((row.hasNonNull("issueSeq") || original.hasNonNull("issueSeq"))
                && !row.path("issueSeq").equals(original.path("issueSeq"))) return false;
        return !row.hasNonNull("memberDataRef") || row.path("memberDataRef").equals(original.path("memberDataRef"));
    }

    private void save(LocalDate day, Check c, JsonNode row) {
        if (!query(" and q.request_id=:id and q.batch_key=:key " + LOCK, day)
                .param("id", c.request())
                .param("key", c.key())
                .query((rs, n) -> rs.getObject(3, OffsetDateTime.class).isEqual(c.version())
                        && json.readTree(rs.getString(4)).equals(c.original()))
                .optional()
                .orElse(false)) return;
        String status = row.path("result").asString("");
        String reason = row.path("reason").asString("");
        if (status.equals("LINKED") || status.equals("CREATED")) {
            if (!row.path("userId").isString()
                    || !reason.isEmpty()
                    || recovery.finish(c, row, null) != RecoverMember.Result.LINKED) return;
        } else {
            if (row.hasNonNull("userId") || row.hasNonNull("firstLoginCompletedAt")) return;
            if (status.equals("HELD")) {
                switch (reason) {
                    case "SOURCE_UNAVAILABLE" -> {}
                    case "PASS_REQUIRED" ->
                        db.sql(
                                        "update migration_member set status='HELD',hold_reason='ITG_PASS_REQUIRED' where member_id=(select member_id from transfer_request where request_id=?)")
                                .param(c.request())
                                .update();
                    case "NAME_MISMATCH", "BIRTH_DATE_MISMATCH" -> {
                        if (!c.request().equals(row.path("firstRequestId").asString(""))) return;
                        recovery.finish(c, row, null);
                    }
                    default -> {
                        return;
                    }
                }
            } else if (!status.equals("WAITING")
                    || !reason.isEmpty()
                    || !row.path("isFirstLoginPending").asBoolean(false)) return;
        }
        db.sql("update transfer_request set waiting_checked_at=clock_timestamp() where request_id=? and batch_key=?")
                .params(c.request(), c.key())
                .update();
    }
}
