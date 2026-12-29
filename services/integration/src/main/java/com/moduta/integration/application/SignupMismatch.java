package com.moduta.integration.application;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.integration.infra.MigrationAccountClient;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-ITG-09 P2. 누락 신고와 선도착 통지는 기존 요청 한 건만 재확인한다. */
@Service
@RequiredArgsConstructor
public class SignupMismatch {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final MigrationAccountClient client;
    private final BusinessNumbers numbers;
    private final JsonMapper json;
    private static final Set<String> REASONS = Set.of("NAME_MISMATCH", "BIRTH_DATE_MISMATCH");

    public Runnable prepare(JsonNode data) {
        String id = data.path("accountRequestId").asString("");
        String reason = data.path("holdReason").asString("");
        if (id.isBlank() || !REASONS.contains(reason) || data.hasNonNull("userId"))
            throw new IllegalArgumentException("가입 보류 통지");
        return check(id, reason).orElseThrow(() -> new IllegalStateException("가입 보류 대조 미확정"));
    }

    public boolean recheck(String id) {
        var result = check(id, "");
        result.ifPresent(action -> tx.executeWithoutResult(t -> action.run()));
        return result.isPresent();
    }

    private record Sent(String state, String body) {}

    private Optional<Runnable> check(String id, String expected) {
        var sent = db.sql("""
 select q.status,coalesce(r.request_data::text,'') from transfer_request q join member_origin o using(origin_id)
 left join temporary_record r on r.request_id=q.request_id
 where q.request_id=? and q.purpose='ACCOUNT' and q.first_sent_at is not null
 and (q.account_result='WAITING' or q.status in ('PROCESSING','UNKNOWN'))
 and o.user_id is null and o.terminated_at is null
 and exists(select from tenant_state where singleton_id=1 and status<>'ENDED')
 and exists(select from migration_member m where m.origin_id=o.origin_id and m.status in ('REGISTERING','WAITING','KEEPING','STAGED'))
 """)
                .param(id)
                .query((r, i) -> new Sent(r.getString(1), r.getString(2)))
                .optional();
        if (sent.isEmpty()) return Optional.of(() -> {});
        String reason = expected;
        if (expected.isEmpty() || !sent.get().state.equals("STORED")) {
            if (sent.get().body.isEmpty()) return Optional.empty();
            var original = json.readTree(sent.get().body);
            var request = original.path(1);
            if (!original.isArray()
                    || original.size() != 2
                    || !id.equals(request.path("accountRequestId").asString(""))
                    || request.path("memberDataRef").asString("").isBlank()) return Optional.empty();
            var body = json.createObjectNode();
            original.path(0).properties().forEach(e -> body.set(e.getKey(), e.getValue()));
            body.putArray("members").add(request);
            var rows = client.members(numbers.nextUuid().toString(), body)
                    .path("data")
                    .path("members");
            if (!rows.isArray() || rows.size() != 1) return Optional.empty();
            var row = rows.path(0);
            for (String field : List.of("accountRequestId", "sourceSystemId", "legacyMemberId", "issueSeq"))
                if (!row.path(field).asString("").equals(request.path(field).asString(""))) return Optional.empty();
            reason = row.path("reason").asString("");
            if (!REASONS.contains(reason)
                    || (!expected.isEmpty() && !expected.equals(reason))
                    || !id.equals(row.path("firstRequestId").asString(""))
                    || !"HELD".equals(row.path("result").asString(""))
                    || row.hasNonNull("userId")
                    || row.hasNonNull("isFirstLoginPending")) return Optional.empty();
        }
        String verified = reason;
        return Optional.of(() -> hold(id, verified));
    }

    private void hold(String id, String reason) {
        var origin = db.sql("""
 select o.origin_id from member_origin o join transfer_request q using(origin_id)
 where q.request_id=? and q.purpose='ACCOUNT' and o.user_id is null and o.terminated_at is null
 and (q.account_result='WAITING' or q.status in ('PROCESSING','UNKNOWN'))
 and not exists(select from transfer_request c where c.origin_id=o.origin_id and c.purpose='MEMBER_CLOSE' and c.status<>'REJECTED')
 and exists(select from tenant_state where singleton_id=1 and status<>'ENDED')
 for update of o,q
 """).param(id).query(String.class).optional();
        if (origin.isEmpty()) return;
        db.sql("update member_origin set is_first_login_pending=null where origin_id=? and user_id is null")
                .param(origin.get())
                .update();
        db.sql("""
 update transfer_request set status='STORED',account_result='WAITING',reason_code=null,responded_at=clock_timestamp(),finalized_at=clock_timestamp()
 where request_id=? and status in ('PROCESSING','UNKNOWN')
 """).param(id).update();
        db.sql("""
 update migration_member set status='HELD',hold_reason=? where origin_id=? and status in ('REGISTERING','WAITING','KEEPING','STAGED')
 """).params("ITG_" + reason, origin.get()).update();
    }
}
