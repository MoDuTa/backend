package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.valid;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-29 이관 회원 일괄 등록 A1. 같은 원천을 함께 닫되 최초 종료 결과는 요청별로 보존한다. */
@Service
@RequiredArgsConstructor
public class CloseMigration {
    private final JdbcClient jdbc;
    private final PrecheckMigration precheck;
    private final WithdrawalMigrationSources withdrawalSources;
    private final Clock clock;
    private final Outbox outbox;

    public record Command(String legacyOrgId, String migrationRef, List<Member> members) {}

    public record Member(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String closeReason) {}

    public record Result(List<Reply> members) {}

    public record Reply(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String result,
            @Nullable String closeType,
            @Nullable String reason,
            @Nullable Instant closedAt) {}

    record Scope(boolean opened, boolean ended) {}

    record Source(
            String id,
            @Nullable String owner,
            String system,
            String key,
            @Nullable String issue,
            boolean closed) {}

    private record Request(
            String id,
            String source,
            String status,
            @Nullable String reason,
            @Nullable String type,
            @Nullable Instant at) {}

    @Transactional
    public Result execute(String tenant, Command c) {
        validate(c);
        var ids = c.members().stream().map(Member::accountRequestId).toList();
        var scope = scope(tenant, c.legacyOrgId(), c.migrationRef(), ids);
        var sources = lockSources(tenant, ids);
        var requests = new HashMap<String, Request>();
        if (!sources.isEmpty()) {
            // 실제 등록 건을 우선한다. 가입·연결을 만들지 않는 중복·보류·거절도 별도 요청 번호로 닫는다.
            for (String sql : List.of("""
                    SELECT request_id,source_id,status,close_reason,close_type,closed_at
                    FROM migration_request WHERE tenant_id=:tenant AND source_id IN (:sources)
                    ORDER BY source_id,request_id FOR UPDATE
                    """, """
                    SELECT request_id,source_id,CASE WHEN closed_at IS NULL THEN first_result ELSE 'CLOSED' END,
                           close_reason,close_type,closed_at
                    FROM migration_receipt WHERE tenant_id=:tenant AND source_id IN (:sources)
                    ORDER BY source_id,request_id FOR UPDATE
                    """)) {
                jdbc.sql(sql)
                        .param("tenant", tenant)
                        .param("sources", sources.keySet())
                        .query((rs, n) -> new Request(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getString(5),
                                rs.getTimestamp(6) == null
                                        ? null
                                        : rs.getTimestamp(6).toInstant()))
                        .list()
                        .forEach(r -> requests.putIfAbsent(r.id(), r));
            }
        }
        var replies = new ArrayList<Reply>();
        for (var member : c.members()) {
            var request = requests.get(member.accountRequestId());
            var source = request == null ? null : sources.get(request.source());
            if (request == null || source == null || "RECEIVED".equals(request.status())) {
                replies.add(reject(member, "NOT_FOUND"));
            } else if (!source.system().equals(member.sourceSystemId())
                    || !Objects.equals(source.issue(), member.issueSeq())
                    || !source.key()
                            .equals(precheck.sourceKey(tenant, member.sourceSystemId(), member.legacyMemberId()))) {
                replies.add(reject(member, "REF_MISMATCH"));
            } else if (source.closed() || "CLOSED".equals(request.status())) {
                replies.add(replay(member, request));
            } else {
                replies.add(close(tenant, scope, member, source, requests));
            }
        }
        return new Result(replies);
    }

    Scope scope(String tenant, String org, String migration, List<String> ids) {
        var scope = jdbc.sql("""
                SELECT f.service_opened_at IS NOT NULL,f.ended_at IS NOT NULL
                FROM migration_scope b JOIN tenant_followup f USING(tenant_id)
                WHERE b.tenant_id=? AND b.migration_id=? AND b.legacy_org_id=? FOR SHARE OF f,b
                """)
                .params(tenant, migration, org)
                .query((rs, n) -> new Scope(rs.getBoolean(1), rs.getBoolean(2)))
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        if (scope.ended()) throw ACC_TENANT_ENDED.failure();
        // 요청 번호는 전국 유일하다. 타 관할의 원천·회원 정보는 읽지 않고 범위 위반만 판정한다.
        boolean mismatch = jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM migration_request WHERE request_id IN (:ids)
                        AND (tenant_id,migration_id)<>(:tenant,:migration)
                    UNION ALL SELECT FROM migration_receipt WHERE request_id IN (:ids)
                        AND (tenant_id,migration_id)<>(:tenant,:migration))
                """)
                .param("ids", ids)
                .param("tenant", tenant)
                .param("migration", migration)
                .query(Boolean.class)
                .single();
        if (mismatch) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
        return scope;
    }

    private static void validate(Command c) {
        if (c.members() == null || c.members().isEmpty() || !valid(c.legacyOrgId()) || !valid(c.migrationRef()))
            throw ACC_INVALID_REQUEST.failure();
        if (c.members().size() > 100) throw ACC_BATCH_LIMIT_EXCEEDED.failure();
        for (var m : c.members()) {
            if (m == null
                    || !valid(m.accountRequestId())
                    || !valid(m.sourceSystemId())
                    || !valid(m.legacyMemberId())
                    || (m.issueSeq() != null && !valid(m.issueSeq()))
                    || m.closeReason() == null
                    || !Set.of("REFUSED", "REVOKED", "LEGACY_LEFT", "POST_OPEN_REVOKED", "RETENTION_EXPIRED")
                            .contains(m.closeReason())) throw ACC_INVALID_REQUEST.failure();
        }
    }

    // F-ACC-30·32와 같은 순서로 잠근다. 기다리는 동안 가입·넘겨받기가 끝나면 새 소유자로 다시 시작한다.
    Map<String, Source> lockSources(String tenant, List<String> ids) {
        return lockSources(tenant, ids, List.of());
    }

    // 기간을 반영하는 동안 탈퇴가 원복되면 양쪽 모두 상대의 변경을 놓칠 수 있다.
    // 아직 소유자가 없는 대기 건도 인증 번호의 계정을 기존 소유자와 함께 먼저 잠근다.
    Map<String, Source> lockSources(String tenant, List<String> ids, List<String> waitingPhones) {
        while (true) {
            jdbc.sql("SAVEPOINT migration_owners").update();
            var owners = jdbc.sql("""
                    SELECT account_id FROM account WHERE account_id IN (
                      SELECT s.account_id FROM migration_source s WHERE s.tenant_id=:tenant AND s.source_id IN (
                        SELECT source_id FROM migration_request WHERE tenant_id=:tenant AND request_id IN (:ids)
                        UNION SELECT source_id FROM migration_receipt WHERE tenant_id=:tenant AND request_id IN (:ids))
                      UNION SELECT account_id FROM citizen_profile WHERE phone_key IN (:phones))
                    ORDER BY account_id FOR UPDATE
                    """)
                    .param("phones", waitingPhones.isEmpty() ? List.of("") : waitingPhones)
                    .param("tenant", tenant)
                    .param("ids", ids)
                    .query(String.class)
                    .list();
            var sources = new HashMap<String, Source>();
            jdbc.sql("""
                    SELECT source_id,account_id,source_system_id,legacy_member_key,issue_round,is_closed
                    FROM migration_source WHERE tenant_id=:tenant AND source_id IN (
                      SELECT source_id FROM migration_request WHERE tenant_id=:tenant AND request_id IN (:ids)
                      UNION SELECT source_id FROM migration_receipt WHERE tenant_id=:tenant AND request_id IN (:ids))
                    ORDER BY source_id FOR UPDATE
                    """)
                    .param("tenant", tenant)
                    .param("ids", ids)
                    .query((rs, n) -> new Source(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            rs.getBoolean(6)))
                    .list()
                    .forEach(s -> sources.put(s.id(), s));
            if (sources.values().stream().allMatch(s -> s.owner() == null || owners.contains(s.owner()))) {
                jdbc.sql("RELEASE SAVEPOINT migration_owners").update();
                return sources;
            }
            jdbc.sql("ROLLBACK TO SAVEPOINT migration_owners").update();
            jdbc.sql("RELEASE SAVEPOINT migration_owners").update();
        }
    }

    private Reply close(String tenant, Scope scope, Member member, Source source, Map<String, Request> requests) {
        String owner = source.owner();
        String status = owner == null
                ? ""
                : jdbc.sql("SELECT status FROM account WHERE account_id=?")
                        .param(owner)
                        .query(String.class)
                        .single();
        if ("WITHDRAWING".equals(status) || (owner == null && withdrawalSources.withdrawalPending(tenant, source.id())))
            return reply(member, "HELD", null, "WITHDRAWING", null);
        boolean pending = "FIRST_LOGIN".equals(status);
        boolean expiry = "RETENTION_EXPIRED".equals(member.closeReason());
        if (expiry || "POST_OPEN_REVOKED".equals(member.closeReason())) {
            if (!scope.opened()) return reject(member, "SERVICE_NOT_STARTED");
            if ((owner != null && !pending && !expiry)
                    || (owner == null
                            && "REJECTED"
                                    .equals(Objects.requireNonNull(requests.get(member.accountRequestId()))
                                            .status()))) return reject(member, "NOT_FIRST_LOGIN_PENDING");
        }
        if (expiry) {
            var outcome = expire(tenant, source.id(), requests);
            if ("RETENTION_UNKNOWN".equals(outcome)) return reply(member, "HELD", null, outcome, null);
            if (outcome != null) return reject(member, outcome);
        } else {
            finish(
                    tenant,
                    source.id(),
                    owner,
                    pending,
                    member.closeReason(),
                    clock.instant().truncatedTo(ChronoUnit.MICROS),
                    requests);
        }
        return replay(member, Objects.requireNonNull(requests.get(member.accountRequestId())));
    }

    // 호출자는 계정(있는 경우)과 원천을 잠근다. 점검 후보를 고른 뒤 기간이 정정되거나 연결될 수 있다.
    boolean expire(String tenant, String source) {
        return expire(tenant, source, new HashMap<>()) == null;
    }

    private @Nullable String expire(String tenant, String source, Map<String, Request> requests) {
        record Deadline(@Nullable String owner, boolean known, boolean due, Instant now, boolean pending) {}
        var state = jdbc.sql("""
            SELECT s.account_id,s.retention_years IS NOT NULL,
                clock_timestamp()>=migration_deadline(f.service_opened_at,s.retention_years),clock_timestamp(),a.status='FIRST_LOGIN'
            FROM migration_source s JOIN tenant_followup f USING(tenant_id)
            LEFT JOIN account a ON s.account_id=a.account_id
            WHERE s.tenant_id=? AND s.source_id=? AND NOT s.is_closed AND f.service_opened_at IS NOT NULL
                AND (s.account_id IS NULL OR a.status='FIRST_LOGIN' OR late_retention_held(s))
            FOR UPDATE OF s FOR SHARE OF f
            """)
                .params(tenant, source)
                .query((rs, n) -> new Deadline(
                        rs.getString(1),
                        rs.getBoolean(2),
                        rs.getBoolean(3),
                        rs.getTimestamp(4).toInstant(),
                        rs.getBoolean(5)))
                .optional();
        if (state.isEmpty()) return "NOT_FIRST_LOGIN_PENDING";
        var row = state.get();
        if (!row.known()) return "RETENTION_UNKNOWN";
        if (!row.due()) return "RETENTION_NOT_EXPIRED";
        if (row.owner() == null && withdrawalSources.withdrawalPending(tenant, source)) return "WITHDRAWING";
        finish(tenant, source, row.owner(), row.pending(), "RETENTION_EXPIRED", row.now(), requests);
        return null;
    }

    // F-ACC-30 계정과 원천 잠금 뒤 가입 판정에 사용한 시각으로만 만료를 확정한다.
    void expireAtFirstLogin(String tenant, String source, String owner, Instant time) {
        finish(tenant, source, owner, true, "RETENTION_EXPIRED", time, new HashMap<>());
    }

    // F-ACC-29 P5. 정상 전환한 계정은 유지하고 기한이 지난 종전 원천만 닫는다.
    void expireAfterFirstLogin(String tenant, String source, String owner, Instant at) {
        finish(tenant, source, owner, false, "RETENTION_EXPIRED", at, new HashMap<>());
    }

    // F-ACC-32 A3은 만료 건을 닫은 뒤 소유자 이전까지 마치고 계정을 한 번만 정리한다.
    void expireForTransfer(String tenant, String source, String owner, Instant at) {
        finish(tenant, source, owner, true, "RETENTION_EXPIRED", at, new HashMap<>(), true);
    }

    private void finish(
            String tenant,
            String source,
            @Nullable String owner,
            boolean pending,
            String reason,
            Instant time,
            Map<String, Request> requests) {
        finish(tenant, source, owner, pending, reason, time, requests, false);
    }

    private void finish(
            String tenant,
            String source,
            @Nullable String owner,
            boolean pending,
            String reason,
            Instant time,
            Map<String, Request> requests,
            boolean transfer) {
        // 계정의 마지막 건인지는 지역과 기관을 가리지 않고, 보류 중인 등록도 포함해 판정한다.
        boolean purge = pending
                && !jdbc.sql("""
                SELECT EXISTS(SELECT FROM migration_request WHERE account_id=? AND status<>'CLOSED'
                    AND (tenant_id,source_id) IS DISTINCT FROM (?,?))
                """)
                        .param(owner)
                        .params(tenant, source)
                        .query(Boolean.class)
                        .single();
        String type = purge ? "ACCOUNT_PURGED" : "LINK_CLOSED";
        var closed = jdbc.sql("""
                UPDATE migration_request SET status='CLOSED',close_reason=?,closed_at=?,
                    close_type=CASE WHEN account_id IS NULL THEN 'REQUEST_CLOSED' ELSE ? END,
                    hold_reason=NULL,held_at=NULL
                WHERE tenant_id=? AND source_id=? AND status IN ('REGISTERED','WAITING','HELD')
                RETURNING request_id,close_type
                """)
                .params(reason, Timestamp.from(time), type, tenant, source)
                .query((rs, n) -> new Request(rs.getString(1), source, "CLOSED", reason, rs.getString(2), time))
                .list();
        closed.forEach(r -> requests.put(r.id(), r));
        if (closed.isEmpty()) {
            jdbc.sql("UPDATE migration_source SET is_closed=true WHERE tenant_id=? AND source_id=? AND NOT is_closed")
                    .params(tenant, source)
                    .update();
        }
        jdbc.sql("""
                UPDATE migration_receipt x SET close_reason=?,closed_at=?,close_type=coalesce((
                    SELECT r.close_type FROM migration_request r WHERE r.tenant_id=x.tenant_id AND r.request_id=x.request_id
                    AND r.source_id=x.source_id),?)
                WHERE x.tenant_id=? AND x.source_id=? AND x.closed_at IS NULL
                RETURNING request_id,close_type
                """)
                .params(reason, Timestamp.from(time), owner == null ? "REQUEST_CLOSED" : type, tenant, source)
                .query((rs, n) -> new Request(rs.getString(1), source, "CLOSED", reason, rs.getString(2), time))
                .list()
                .forEach(r -> requests.put(r.id(), r));
        if (purge && !transfer && owner != null) purgeAccount(owner, time);
    }

    private void eraseSource(String tenant, String source) {
        jdbc.sql("""
                UPDATE migration_request SET account_id=NULL,check_id=NULL,input_hash=NULL
                WHERE tenant_id=? AND source_id=? AND status='CLOSED'
                """).params(tenant, source).update();
        jdbc.sql("""
                UPDATE migration_source SET account_id=NULL,legacy_member_cipher=NULL
                WHERE tenant_id=? AND source_id=? AND is_closed
                """).params(tenant, source).update();
        jdbc.sql("DELETE FROM migration_match WHERE tenant_id=? AND source_id=?")
                .params(tenant, source)
                .update();
    }

    void purgeAccount(String owner, Instant time) {
        record Owned(String tenant, String source) {}
        var sources = jdbc.sql("""
                SELECT tenant_id,source_id FROM migration_source WHERE account_id=? AND is_closed
                ORDER BY tenant_id,source_id FOR UPDATE
                """)
                .param(owner)
                .query((rs, n) -> new Owned(rs.getString(1), rs.getString(2)))
                .list();
        for (var s : sources) eraseSource(s.tenant(), s.source());
        deletePendingAccount(owner, time);
    }

    private void deletePendingAccount(String owner, Instant time) {
        jdbc.sql("DELETE FROM signup_proof WHERE account_id=?").param(owner).update();
        var applications = jdbc.sql("""
                DELETE FROM first_login_application WHERE account_id=? RETURNING signup_request_id,status
                """)
                .param(owner)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list();
        for (var application : applications) {
            if (Set.of("IN_PROGRESS", "APPROVED").contains(application.getValue()))
                outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-01", 1, SignupAccounts.Cleanup.class),
                        "signup-consent-cleanup-requested",
                        application.getKey(),
                        new SignupAccounts.Cleanup(owner, application.getKey(), "FIRST_LOGIN", "CLEANUP")));
        }
        jdbc.sql("DELETE FROM citizen_profile WHERE account_id=?").param(owner).update();
        // 프로필이 사라진 첫 로그인 전 계정만 trg_phone_secret이 한도 전용 기록으로 바꾼다.
        jdbc.sql("DELETE FROM phone_challenge WHERE account_id=? AND " + ExpireDetachedChallenges.EXPIRED)
                .params(owner, Timestamp.from(time), Timestamp.from(time))
                .update();
        jdbc.sql("UPDATE phone_challenge SET account_id=NULL WHERE account_id=?")
                .param(owner)
                .update();
        if (jdbc.sql("DELETE FROM account WHERE account_id=? AND role_code='CITIZEN' AND status='FIRST_LOGIN'")
                        .param(owner)
                        .update()
                != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
    }

    private static Reply replay(Member m, Request r) {
        if (r.type() == null || r.at() == null) return reject(m, "NOT_FOUND");
        if (!m.closeReason().equals(r.reason())) return reject(m, "REF_MISMATCH");
        return reply(m, "CLOSED", r.type(), null, r.at());
    }

    private static Reply reject(Member m, String reason) {
        return reply(m, "REJECTED", null, reason, null);
    }

    private static Reply reply(
            Member m, String result, @Nullable String type, @Nullable String reason, @Nullable Instant at) {
        return new Reply(
                m.accountRequestId(), m.sourceSystemId(), m.legacyMemberId(), m.issueSeq(), result, type, reason, at);
    }
}
