package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.valid;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-29 이관 회원 일괄 등록 P5. 등록 당시 요청으로 종료 확정본의 기간을 수신한다. */
@Service
@RequiredArgsConstructor
public class ApplyMigrationRetention {
    private final JdbcClient jdbc;
    private final PrecheckMigration precheck;
    private final CloseMigration close;
    private final MigrationLinks links;
    private final SignupPhones phones;
    private final PersonalData data;

    public record Command(
            String legacyOrgId,
            String migrationRef,
            String sourceVersion,
            String finalId,
            String previousId,
            List<Member> members) {}

    public record Member(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            Integer retentionYears) {}

    public record Result(List<Reply> members) {}

    public record Reply(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String result,
            @Nullable String reason,
            @Nullable String sourceVersion,
            @Nullable String finalId,
            @Nullable String previousId,
            @Nullable Integer retentionYears) {}

    private record Origin(
            String system, String legacy, @Nullable String issue) {}

    private record Period(
            String source,
            @Nullable String version,
            @Nullable String current,
            @Nullable String previous,
            @Nullable Integer years,
            boolean linked,
            boolean verified) {}

    @Transactional
    public Result execute(String tenant, Command c) {
        validate(c);
        var ids = c.members().stream().map(Member::accountRequestId).toList();
        close.scope(tenant, c.legacyOrgId(), c.migrationRef(), ids);
        lockWaitingPhones(tenant, ids, c);
        var sources = close.lockSources(tenant, ids);
        var periods = periods(tenant, c, ids);
        var replies = new ArrayList<Reply>();
        for (var m : c.members()) {
            var p = periods.get(m.accountRequestId());
            var s = p == null ? null : sources.get(p.source());
            if (s == null || p == null) replies.add(reject(m, "NOT_FOUND"));
            else if (!s.system().equals(m.sourceSystemId())
                    || !Objects.equals(s.issue(), m.issueSeq())
                    || !s.key().equals(precheck.sourceKey(tenant, m.sourceSystemId(), m.legacyMemberId()))) {
                replies.add(reject(m, "REF_MISMATCH"));
            } else replies.add(apply(tenant, c, m, s, p));
        }
        return new Result(replies);
    }

    private static void validate(Command c) {
        if (!valid(c.legacyOrgId())
                || !valid(c.migrationRef())
                || !valid(c.sourceVersion())
                || !valid(c.finalId())
                || !valid(c.previousId())
                || c.finalId().equals(c.previousId())
                || c.members() == null
                || c.members().isEmpty()) throw ACC_INVALID_REQUEST.failure();
        if (c.members().size() > 100) throw ACC_BATCH_LIMIT_EXCEEDED.failure();
        var ids = new HashSet<String>();
        var origins = new HashSet<Origin>();
        for (var m : c.members()) {
            if (m == null
                    || !valid(m.accountRequestId())
                    || !valid(m.sourceSystemId())
                    || !valid(m.legacyMemberId())
                    || (m.issueSeq() != null && !valid(m.issueSeq()))
                    || m.retentionYears() == null
                    || (m.retentionYears() != 1 && m.retentionYears() != 3)
                    || !ids.add(m.accountRequestId())
                    || !origins.add(new Origin(m.sourceSystemId(), m.legacyMemberId(), m.issueSeq())))
                throw ACC_INVALID_REQUEST.failure();
        }
    }

    // 가입과 번호 잠금을 공유한다. 키 교체 시에도 현재 키 순으로 잠가 가입과 기간 수신 사이의 누락을 막는다.
    private void lockWaitingPhones(String tenant, List<String> ids, Command command) {
        var shortIds = new ArrayList<String>();
        for (var m : command.members()) if (m.retentionYears() == 1) shortIds.add(m.accountRequestId());
        if (shortIds.isEmpty()) shortIds.add(""); // 빈 IN 목록을 피한다. 빈 요청 번호는 허용하지 않는다.
        var numbers = jdbc.sql("""
            SELECT s.source_id,s.phone_cipher FROM migration_source s
            JOIN migration_request q USING(tenant_id,source_id)
            JOIN tenant_followup f USING(tenant_id)
            WHERE s.tenant_id=:tenant AND s.retention_final_id IS DISTINCT FROM :current
              AND migration_link_allowed(f.service_opened_at,
                    CASE WHEN q.request_id IN (:shortIds) OR EXISTS (
                        SELECT FROM migration_receipt x WHERE x.tenant_id=s.tenant_id
                         AND x.source_id=s.source_id AND x.request_id IN (:shortIds))
                    THEN 1 ELSE 3 END,clock_timestamp()) AND q.status='WAITING' AND NOT s.is_closed AND s.phone_cipher IS NOT NULL
              AND (q.request_id IN (:ids) OR EXISTS (
                  SELECT FROM migration_receipt h WHERE h.tenant_id=s.tenant_id
                    AND h.source_id=s.source_id AND h.request_id IN (:ids)))
            """)
                .param("tenant", tenant)
                .param("ids", ids)
                .param("current", command.finalId())
                .param("shortIds", shortIds)
                .query((r, n) -> data.open("migration_source", r.getString(1), "phone_cipher", r.getBytes(2)))
                .list();
        if (numbers.isEmpty()) return;
        var version = data.version("phone");
        numbers.stream()
                .distinct()
                .sorted(Comparator.comparing(number -> data.digest("phone", version, number)))
                .forEach(phones::lock);
    }

    private Map<String, Period> periods(String tenant, Command c, List<String> ids) {
        var result = new HashMap<String, Period>();
        jdbc.sql("""
            WITH registered AS (
                SELECT request_id,source_id FROM migration_request WHERE tenant_id=:tenant
                    AND migration_id=:migration AND request_id IN (:ids) AND status<>'RECEIVED'
                UNION SELECT request_id,source_id FROM migration_receipt WHERE tenant_id=:tenant
                    AND migration_id=:migration AND request_id IN (:ids)
            )
            SELECT r.request_id,s.source_id,s.retention_source_version,s.retention_final_id,
                s.retention_previous_id,s.retention_years,a.status<>'FIRST_LOGIN',
                EXISTS(SELECT FROM migration_check c JOIN migration_match m USING(tenant_id,check_id)
                    JOIN migration_scope b ON b.tenant_id=c.tenant_id AND b.legacy_org_id=c.legacy_org_id
                    WHERE c.tenant_id=:tenant AND c.legacy_org_id=:org AND c.status='DONE'
                      AND c.snapshot_version=:version AND c.migration_id=:current
                      AND b.migration_id=:previous AND m.source_id=s.source_id)
            FROM registered r JOIN migration_source s ON s.tenant_id=:tenant AND s.source_id=r.source_id
            LEFT JOIN account a ON a.account_id=s.account_id
            """)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .param("ids", ids)
                .param("org", c.legacyOrgId())
                .param("version", c.sourceVersion())
                .param("current", c.finalId())
                .param("previous", c.previousId())
                .query((r, n) -> Map.entry(
                        r.getString(1),
                        new Period(
                                r.getString(2),
                                r.getString(3),
                                r.getString(4),
                                r.getString(5),
                                r.getObject(6, Integer.class),
                                r.getBoolean(7),
                                r.getBoolean(8))))
                .list()
                .forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    private Reply apply(String tenant, Command c, Member m, CloseMigration.Source s, Period p) {
        if (c.finalId().equals(p.current())
                && c.sourceVersion().equals(p.version())
                && c.previousId().equals(p.previous())
                && m.retentionYears().equals(p.years())) return success(c, m, "UNCHANGED");
        if (s.closed()) return reject(m, "ALREADY_CLOSED");
        if (p.linked()) return reject(m, "ALREADY_LINKED");
        if (c.finalId().equals(p.current())
                || c.finalId().equals(p.previous())
                || c.sourceVersion().equals(p.version())) return reject(m, "VERSION_CONFLICT");
        boolean follows = p.current() == null
                ? c.migrationRef().equals(c.previousId()) || c.migrationRef().equals(c.finalId())
                : c.previousId().equals(p.current());
        if (!follows) return held(m, "PREVIOUS_MISMATCH");
        if (!p.verified()) return held(m, "VERSION_NOT_READY");
        jdbc.sql("""
            UPDATE migration_source SET retention_years=?,retention_final_id=?,retention_previous_id=?,retention_source_version=?
            WHERE tenant_id=? AND source_id=?
            """)
                .params(m.retentionYears(), c.finalId(), c.previousId(), c.sourceVersion(), tenant, s.id())
                .update();
        if (!close.expire(tenant, s.id()) && s.owner() == null) links.afterRetention(tenant, s.id());
        return success(c, m, "APPLIED");
    }

    private static Reply success(Command c, Member m, String result) {
        return new Reply(
                m.accountRequestId(),
                m.sourceSystemId(),
                m.legacyMemberId(),
                m.issueSeq(),
                result,
                null,
                c.sourceVersion(),
                c.finalId(),
                c.previousId(),
                m.retentionYears());
    }

    private static Reply reject(Member m, String reason) {
        return new Reply(
                m.accountRequestId(),
                m.sourceSystemId(),
                m.legacyMemberId(),
                m.issueSeq(),
                "REJECTED",
                reason,
                null,
                null,
                null,
                null);
    }

    private static Reply held(Member m, String reason) {
        return new Reply(
                m.accountRequestId(),
                m.sourceSystemId(),
                m.legacyMemberId(),
                m.issueSeq(),
                "HELD",
                reason,
                null,
                null,
                null,
                null);
    }
}
