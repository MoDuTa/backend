package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.valid;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-29 이관 회원 일괄 등록 P2. 최초 인수 증빙과 당시 저장 결과만 회신한다. */
@Service
@RequiredArgsConstructor
public class TakeOverMigration {
    private final JdbcClient jdbc;
    private final CloseMigration close;
    private final BusinessNumbers numbers;
    private final DatabaseTime time;

    public record Command(String legacyOrgId, String migrationRef, List<Item> items) {}

    public record Item(String accountRequestId, String lastCheckedAt, String unresolvedReason) {}

    public record Result(List<Reply> items) {}

    public record Reply(
            String accountRequestId,
            boolean isTakenOver,
            String storedResult,
            @Nullable String handoverRef,
            @Nullable Instant receivedAt) {}

    @Transactional
    public Result execute(String tenant, Command command) {
        var checked = validate(command);
        var ids = List.copyOf(checked.keySet());
        var migration = command.migrationRef();
        RegisterMigration.lockRequestIds(jdbc, ids);
        requireEnded(tenant, command, ids);
        // 만료·종료와 같은 순서로 소유자와 원천을 잠근 다음 원 등록과 접수 기록을 읽는다.
        close.lockSources(tenant, ids);
        var args = new ArrayList<Object>();
        args.add(tenant);
        args.add(migration);
        args.add(Timestamp.from(time.now()));
        for (var item : command.items()) {
            args.add(item.accountRequestId());
            args.add(numbers.next());
            args.add(checked.get(item.accountRequestId()));
            args.add(item.unresolvedReason());
        }
        // 등록이 없는 번호도 전국 유일한 요청 번호로 선점한다. 역순으로 겹친 두 묶음도 같은 순서로 쓴다.
        var rows = String.join(",", Collections.nCopies(ids.size(), "(?,?,?::timestamptz,?)"));
        jdbc.sql("""
                WITH scope(tenant_id,migration_id,received_at) AS (VALUES (?,?,?::timestamptz)),
                     items(request_id,ref,checked_at,reason) AS (VALUES %s)
                INSERT INTO migration_request AS r
                    (tenant_id,migration_id,request_id,status,first_result,handover_ref,received_at,
                     last_checked_at,unresolved_reason,stored_result)
                SELECT tenant_id,migration_id,request_id,'RECEIVED','UNKNOWN',ref,received_at,
                       checked_at,reason,migration_handover_result(tenant_id,migration_id,request_id)
                FROM scope CROSS JOIN items ORDER BY request_id
                ON CONFLICT (request_id) DO UPDATE SET handover_ref=excluded.handover_ref,
                    received_at=excluded.received_at,last_checked_at=excluded.last_checked_at,
                    unresolved_reason=excluded.unresolved_reason,stored_result=excluded.stored_result
                WHERE r.tenant_id=excluded.tenant_id AND r.migration_id=excluded.migration_id
                  AND r.handover_ref IS NULL
                """.formatted(rows)).params(args).update();

        var proof = jdbc.sql("""
                SELECT request_id,handover_ref,received_at,stored_result
                FROM migration_request WHERE tenant_id=:tenant AND migration_id=:migration AND request_id IN (:ids)
                """)
                .param("tenant", tenant)
                .param("migration", migration)
                .param("ids", ids)
                .query((rs, n) -> {
                    var ref = rs.getString("handover_ref");
                    var at = rs.getTimestamp("received_at");
                    boolean taken = ref != null && at != null;
                    return new Reply(
                            rs.getString("request_id"),
                            taken,
                            rs.getString("stored_result"),
                            taken ? ref : null,
                            taken ? at.toInstant() : null);
                })
                .list();
        // 최초 인수 경쟁에서 다른 관할이 같은 번호를 먼저 확보하면 묶음 전체를 되돌린다.
        if (proof.size() != ids.size()) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        var byId = new HashMap<String, Reply>();
        proof.forEach(row -> byId.put(row.accountRequestId(), row));
        return new Result(ids.stream().map(byId::get).toList());
    }

    private void requireEnded(String tenant, Command c, List<String> ids) {
        boolean ended = jdbc.sql("""
                SELECT f.ended_at IS NOT NULL FROM migration_scope s JOIN tenant_followup f USING(tenant_id)
                WHERE s.tenant_id=? AND s.legacy_org_id=? AND s.migration_id=? FOR SHARE OF s,f
                """)
                .params(tenant, c.legacyOrgId(), c.migrationRef())
                .query(Boolean.class)
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        if (!ended) throw ACC_TENANT_NOT_ENDED.failure();
        boolean mismatch = jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM migration_request WHERE request_id IN (:ids)
                      AND (tenant_id,migration_id)<>(:tenant,:migration)
                    UNION ALL SELECT FROM migration_receipt WHERE request_id IN (:ids)
                      AND (tenant_id,migration_id)<>(:tenant,:migration))
                """)
                .param("ids", ids)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .query(Boolean.class)
                .single();
        if (mismatch) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
    }

    private static Map<String, Timestamp> validate(Command c) {
        if (!valid(c.legacyOrgId())
                || !valid(c.migrationRef())
                || c.items() == null
                || c.items().isEmpty()) throw ACC_INVALID_REQUEST.failure();
        if (c.items().size() > 100) throw ACC_BATCH_LIMIT_EXCEEDED.failure();
        var checked = new LinkedHashMap<String, Timestamp>();
        for (var item : c.items()) {
            if (item == null
                    || !valid(item.accountRequestId())
                    || item.lastCheckedAt() == null
                    || item.unresolvedReason() == null
                    || !Set.of("NO_RESPONSE", "HELD", "REF_MISMATCH").contains(item.unresolvedReason()))
                throw ACC_INVALID_REQUEST.failure();
            try {
                var at = Timestamp.from(
                        OffsetDateTime.parse(item.lastCheckedAt()).toInstant());
                if (checked.putIfAbsent(item.accountRequestId(), at) != null) throw ACC_INVALID_REQUEST.failure();
            } catch (DateTimeParseException | IllegalArgumentException invalid) {
                throw ACC_INVALID_REQUEST.failure();
            }
        }
        return checked;
    }
}
