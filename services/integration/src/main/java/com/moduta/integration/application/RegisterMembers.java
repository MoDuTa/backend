package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.MigrationAccountClient;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-ITG-09 계정 원문은 읽지 않고 전체 기관을 검사한 뒤 회원별 요청을 보낸다. */
@Service
@RequiredArgsConstructor
public class RegisterMembers {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private final MigrationAccountClient client;

    private record Owner(String system, String legacy, String seq) {}

    private record Candidate(String member, String origin, Owner owner, String ref, String manifest) {}

    private record Request(String id, Candidate row, JsonNode body) {}

    private record Batch(String key, JsonNode body, List<Request> requests) {}

    private static void require(boolean ok) {
        if (!ok) throw new IllegalStateException("이관 계정 결과 대조 필요");
    }

    private String id() {
        return numbers.nextUuid().toString();
    }

    private Owner owner(JsonNode row) {
        return new Owner(
                row.path("sourceSystemId").asString(""),
                row.path("legacyMemberId").asString(""),
                row.path("issueSeq").asString(""));
    }

    private ObjectNode identity(Owner owner) {
        var body = json.createObjectNode().put("sourceSystemId", owner.system).put("legacyMemberId", owner.legacy);
        if (!owner.seq.isBlank()) body.put("issueSeq", owner.seq);
        return body;
    }

    private ObjectNode header(String migration, String service) {
        require(!service.isBlank() && service.length() <= 100);
        return db.sql("""
 select legacy_org_id,source_version,closure_id,closed_at from migration where migration_id=? and is_current and status='VERIFIED' and revoked_at is null
 """)
                .param(migration)
                .query((r, n) -> json.createObjectNode()
                        .put("legacyOrgId", r.getString(1))
                        .put("serviceName", service)
                        .put("sourceVersion", r.getString(2))
                        .put("closureRef", r.getString(3))
                        .put(
                                "closureConfirmedAt",
                                r.getObject(4, OffsetDateTime.class).toString())
                        .put("migrationRef", migration))
                .single();
    }

    private void lock(String migration) {
        require(db.sql(
                        "select status in ('READY','ACTIVE') and (service_opened_at is null or clock_timestamp()<service_opened_at+interval '3 years') from tenant_state where singleton_id=1 for share")
                .query(Boolean.class)
                .single());
        require(db.sql(
                        "select is_current and status='VERIFIED' and revoked_at is null and precheck_failed_at is null from migration where migration_id=? for update")
                .param(migration)
                .query(Boolean.class)
                .single());
    }

    public void execute(String migration, String service) {
        var head = header(migration, service);
        var members = db.sql("""
 select m.member_id,m.origin_id,source_system_id,legacy_member_id,coalesce(issue_seq,''),t.account_ref,t.normalized_data->>'manifest'
 from migration_member m join member_origin o using(origin_id) join temporary_record t using(member_id) join migration_file f using(file_id)
 where m.migration_id=? and f.kind='MEMBER' and m.status<>'ENDED' and o.terminated_at is null order by f.file_id,t.line_no
 """)
                .param(migration)
                .query((r, i) -> new Candidate(
                        r.getString(1),
                        r.getString(2),
                        new Owner(r.getString(3), r.getString(4), r.getString(5)),
                        r.getString(6),
                        r.getString(7)))
                .list();
        if (members.isEmpty()) return;
        require(members.stream().map(Candidate::manifest).distinct().count() == 1);
        boolean checked = Boolean.TRUE.equals(tx.execute(t -> {
            lock(migration);
            return db.sql(
                                    "update migration set precheck_started_at=coalesce(precheck_started_at,clock_timestamp()) where migration_id=? and phone_checked_at is null")
                            .param(migration)
                            .update()
                    == 0;
        }));
        if (!checked) {
            var body = head.deepCopy().put("memberDataRef", members.getFirst().manifest);
            body.set(
                    "sourceSystemIds",
                    json.valueToTree(members.stream()
                            .map(r -> r.owner.system)
                            .distinct()
                            .sorted()
                            .toList()));
            JsonNode data;
            try {
                data = client.check(body).path("data");
            } catch (com.moduta.common.core.error.RemoteCallException ex) {
                if (Integer.valueOf(409).equals(ex.getStatus()) && ex.hasCode("ACC_MIGRATION_SCOPE_MISMATCH"))
                    failPrecheck(migration);
                throw ex;
            }
            if ("FAILED".equals(data.path("status").asString(""))
                    && data.path("sourceVersion").equals(head.path("sourceVersion"))) {
                failPrecheck(migration);
                return;
            }
            if ("CHECKING".equals(data.path("status").asString(""))) return;
            require("DONE".equals(data.path("status").asString(""))
                    && data.path("sourceVersion").equals(head.path("sourceVersion"))
                    && data.path("duplicates").isArray());
            Map<Owner, String> holds = new HashMap<>();
            for (var issue : data.path("duplicates")) {
                var o = owner(issue);
                require(members.stream().anyMatch(r -> r.owner.equals(o)));
                String reason = switch (issue.path("reason").asString("")) {
                    case "INVALID" -> "ITG_PHONE_INVALID";
                    case "BIRTH_DATE_INVALID" -> "ITG_BIRTH_DATE_INVALID";
                    case "DUPLICATE", "CONFLICT" -> "ITG_MEMBER_CONFLICT";
                    default -> throw new IllegalStateException("검사 사유");
                };
                require(holds.put(o, reason) == null);
            }
            tx.executeWithoutResult(t -> {
                lock(migration);
                if (db.sql(
                                        "update migration set phone_checked_at=clock_timestamp(),phone_checked_version=source_version where migration_id=? and phone_checked_at is null")
                                .param(migration)
                                .update()
                        != 1) return;
                for (var r : members)
                    if (holds.containsKey(r.owner))
                        db.sql(
                                        "update migration_member set status='HELD',hold_reason=? where member_id=? and status='STAGED'")
                                .params(Objects.requireNonNull(holds.get(r.owner)), r.member)
                                .update();
            });
        }
        var batches = Objects.requireNonNull(tx.execute(t -> plan(migration, head, members)));
        for (var batch : batches) {
            var response = client.members(batch.key, batch.body).path("data").path("members");
            tx.executeWithoutResult(t -> apply(batch, response));
        }
    }

    private List<Batch> plan(String migration, ObjectNode head, List<Candidate> members) {
        lock(migration);
        Map<String, List<Request>> grouped = new LinkedHashMap<>();
        Map<String, ObjectNode> headers = new HashMap<>();
        String key = id();
        int size = 0;
        for (var row : members) {
            String state = db.sql(
                            "select case when t.service_opened_at is null or clock_timestamp()<member_deadline(m.origin_id,t.service_opened_at) then m.status else 'EXPIRED' end from migration_member m cross join tenant_state t where t.singleton_id=1 and m.member_id=? for update of m")
                    .param(row.member)
                    .query(String.class)
                    .single();
            if ("EXPIRED".equals(state)) continue;
            if ("HELD".equals(state)) {
                int resumed = db.sql(
                                "update migration_member set status='REGISTERING',hold_reason=null where member_id=? and status='HELD' and hold_reason='ITG_ACCOUNT_DEFERRED' and exists(select from transfer_request where origin_id=? and purpose='ACCOUNT' and status='HELD' and reason_code='ITG_ACCOUNT_DEFERRED')")
                        .params(row.member, row.origin)
                        .update();
                if (resumed == 1) state = "REGISTERING";
            }
            if (!Set.of("STAGED", "REGISTERING").contains(state)) continue;
            var old = db.sql(
                            "select request_id,batch_key,status,member_id from transfer_request where origin_id=? and purpose='ACCOUNT' and status not in ('REJECTED','ENDED')")
                    .param(row.origin)
                    .query((r, i) -> List.of(r.getString(1), r.getString(2), r.getString(3), r.getString(4)))
                    .optional();
            if (old.isPresent()
                    && (old.get().get(2).equals("PROCESSING")
                            || old.get().get(2).equals("HELD"))) {
                var prior = old.get();
                var saved =
                        db.sql("""
select t.request_data::text from transfer_request q join temporary_record t on t.request_id=q.request_id
where q.request_id=? and t.request_data is not null and (q.status='PROCESSING' or (q.status='HELD' and q.reason_code='ITG_ACCOUNT_DEFERRED'))
and not exists(select from transfer_request x where x.origin_id=q.origin_id and x.purpose='MEMBER_CLOSE')
for update of q
""").param(prior.getFirst()).query(String.class).optional();
                if (saved.isPresent()) {
                    var pair = json.readTree(saved.get());
                    var body = pair.path(1);
                    require(owner(body).equals(row.owner)
                            && prior.getFirst()
                                    .equals(body.path("accountRequestId").asString("")));
                    headers.put(prior.get(1), (ObjectNode) pair.path(0));
                    db.sql(
                                    "update transfer_request set status='PROCESSING',responded_at=null,reason_code=null,attempt_no=attempt_no+1 where request_id=?")
                            .param(prior.getFirst())
                            .update();
                    db.sql(
                                    "update migration_member set status='REGISTERING',hold_reason=null where member_id in (?,?) and status in ('STAGED','HELD','REGISTERING')")
                            .params(row.member, prior.get(3))
                            .update();
                    grouped.computeIfAbsent(prior.get(1), k -> new ArrayList<>())
                            .add(new Request(prior.getFirst(), row, body));
                    continue;
                }
            }
            if (old.isPresent() && !old.get().get(3).equals(row.member)) {
                int inherited = db.sql(
                                "update migration_member n set status='HELD',hold_reason=p.hold_reason from migration_member p where p.member_id=? and p.origin_id=n.origin_id and p.status='HELD' and n.member_id=?")
                        .params(old.get().get(3), row.member)
                        .update();
                if (inherited == 0 && old.get().get(2).equals("STORED"))
                    db.sql("update migration_member set status='KEEPING' where member_id=?")
                            .param(row.member)
                            .update();
                continue;
            }
            if (old.isEmpty() && size == 500) {
                key = id();
                size = 0;
            }
            String batch = old.isPresent() ? old.get().get(1) : key;
            String request = old.isPresent() ? old.get().getFirst() : id();
            var data = identity(row.owner).put("accountRequestId", request).put("memberDataRef", row.ref);
            String hash = ReceiveAssets.digest(json.writeValueAsBytes(List.of(head, data)));
            if (old.isEmpty()) {
                size++;
                db.sql("""
 insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key)
 values(?,?,?,'ACCOUNT',?,'PROCESSING',clock_timestamp(),1,?)
 """).params(request, row.member, row.origin, hash, batch).update();
                db.sql("update migration_member set status='REGISTERING' where member_id=?")
                        .param(row.member)
                        .update();
                db.sql(
                                "update temporary_record set request_id=?,request_data=cast(? as jsonb) where member_id=? and account_ref is not null")
                        .params(request, json.writeValueAsString(List.of(head, data)), row.member)
                        .update();
            } else
                require(db.sql(
                                        "update transfer_request set attempt_no=attempt_no+1 where request_id=? and request_hash=? and status='PROCESSING'")
                                .params(request, hash)
                                .update()
                        == 1);
            grouped.computeIfAbsent(batch, k -> new ArrayList<>()).add(new Request(request, row, data));
        }
        List<Batch> batches = new ArrayList<>();
        grouped.forEach((k, list) -> {
            // 같은 멱등 키의 회원 배열은 정정본의 행 순서에 영향을 받지 않는다.
            list.sort(java.util.Comparator.comparing(Request::id));
            var body = headers.getOrDefault(k, head).deepCopy();
            body.set(
                    "members", json.valueToTree(list.stream().map(Request::body).toList()));
            String sending = k;
            if (db.sql("select count(*) from transfer_request where batch_key=? and purpose='ACCOUNT'")
                            .param(k)
                            .query(Integer.class)
                            .single()
                    != list.size()) {
                sending = id();
                require(db.sql(
                                        "update transfer_request set batch_key=:next where batch_key=:old and request_id in (:ids) and status='PROCESSING'")
                                .param("old", k)
                                .param("next", sending)
                                .param("ids", list.stream().map(Request::id).toList())
                                .update()
                        == list.size());
            }
            batches.add(new Batch(sending, body, list));
        });
        return batches;
    }

    private void apply(Batch batch, JsonNode rows) {
        require(rows.isArray() && rows.size() == batch.requests.size());
        Map<String, JsonNode> answers = new HashMap<>();
        for (var row : rows) require(answers.put(row.path("accountRequestId").asString(""), row) == null);
        for (var req : batch.requests) {
            var answer = Objects.requireNonNull(answers.get(req.id));
            require(owner(answer).equals(req.row.owner));
            String result = answer.path("result").asString("");
            if (result.equals("CLOSED")) {
                String reason = answer.path("reason").asString("");
                if (answer.hasNonNull("userId")
                        || !Set.of("ORG_EXCLUDED", "MIGRATION_CLOSED", "WITHDRAWN")
                                .contains(reason)) continue;
                if (db.sql(
                                        "select exists(select from member_origin where origin_id=? and terminated_at is null and is_first_login_pending is not false for update)")
                                .param(req.row.origin)
                                .query(Boolean.class)
                                .single()
                        && db.sql(
                                                "update transfer_request set status='ENDED',reason_code='ITG_RECOVERY_STOPPED',responded_at=clock_timestamp(),finalized_at=clock_timestamp() where request_id=? and batch_key=? and status='PROCESSING'")
                                        .params(req.id, batch.key)
                                        .update()
                                == 1) {
                    EndMemberRecords.end(
                            db, req.row.origin, reason.equals("WITHDRAWN") ? "WITHDRAWN" : "MEMBER_CLOSED");
                }
                continue;
            }
            boolean success = Set.of("WAITING", "CREATED", "LINKED").contains(result);
            boolean held = result.equals("HELD");
            require(success || held || result.equals("REJECTED"));
            String user = answer.path("userId").asString("");
            boolean pending = answer.path("isFirstLoginPending").asBoolean(false);
            if (result.equals("WAITING")) require(user.isEmpty() && pending);
            else if (success)
                require(!user.isBlank() && answer.path("isFirstLoginPending").isBoolean());
            else require(user.isEmpty());
            String reason = switch (answer.path("reason").asString("")) {
                case "WITHDRAWING", "SOURCE_UNAVAILABLE" -> "ITG_ACCOUNT_DEFERRED";
                case "PASS_REQUIRED",
                        "PHONE_INVALID",
                        "NAME_MISMATCH",
                        "BIRTH_DATE_INVALID",
                        "BIRTH_DATE_MISMATCH",
                        "IDENTITY_INCOMPLETE" -> "ITG_" + answer.path("reason").asString();
                default -> "ITG_MEMBER_CONFLICT";
            };
            int stored = db.sql("""
 update transfer_request set status=?,account_result=?,result_ref=nullif(?,''),reason_code=?,responded_at=clock_timestamp(),finalized_at=case when ? then clock_timestamp() end
 where request_id=? and status='PROCESSING' and batch_key=?
 """)
                    .param(success ? "STORED" : held ? "HELD" : "REJECTED")
                    .param(success ? result : null)
                    .param(user)
                    .param(success ? null : reason)
                    .param(!held)
                    .param(req.id)
                    .param(batch.key)
                    .update();
            if (stored == 0) continue;
            if (result.equals("WAITING") && answer.hasNonNull("firstAcceptedAt")) {
                db.sql(
                                "update transfer_request set account_received_at=coalesce(account_received_at,?) where request_id=?")
                        .params(
                                OffsetDateTime.parse(
                                        answer.path("firstAcceptedAt").asString()),
                                req.id)
                        .update();
            }
            if (result.equals("WAITING"))
                require(db.sql(
                                        "update member_origin set is_first_login_pending=true where origin_id=? and terminated_at is null and user_id is null")
                                .param(req.row.origin)
                                .update()
                        == 1);
            if (!user.isBlank())
                require(db.sql(
                                        "update member_origin set user_id=?,is_first_login_pending=? where origin_id=? and terminated_at is null and (user_id is null or user_id=?)")
                                .params(user, pending, req.row.origin, user)
                                .update()
                        == 1);
            db.sql(
                            "update migration_member set status=?,hold_reason=? where (member_id=? or member_id=(select member_id from transfer_request where request_id=?)) and status='REGISTERING'")
                    .param(success ? "KEEPING" : "HELD")
                    .param(success ? null : reason)
                    .param(req.row.member)
                    .param(req.id)
                    .update();
        }
    }

    private void failPrecheck(String migration) {
        tx.executeWithoutResult(t -> db.sql("""
update migration set precheck_failed_at=clock_timestamp()
where migration_id=? and is_current and status='VERIFIED' and phase='FINAL' and revoked_at is null
and phone_checked_at is null and precheck_failed_at is null
""").param(migration).update());
    }
}
