package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.valid;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.error.BusinessException;
import java.sql.Timestamp;
import java.time.Instant;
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
    private final FirstLoginRegistrations registrations;
    private final LateRetentionKeys lateKeys;

    public record Command(
            String legacyOrgId,
            String migrationRef,
            String sourceVersion,
            String finalId,
            String previousId,
            List<Member> members,
            @Nullable EmptyRosterEvidence emptyRosterEvidence) {
        public Command(
                String legacyOrgId,
                String migrationRef,
                String sourceVersion,
                String finalId,
                String previousId,
                List<Member> members) {
            this(legacyOrgId, migrationRef, sourceVersion, finalId, previousId, members, null);
        }
    }

    public record Member(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            Integer retentionYears,
            @Nullable List<@Nullable Correction> correctionHistory) {
        public Member(
                String accountRequestId,
                String sourceSystemId,
                String legacyMemberId,
                @Nullable String issueSeq,
                Integer retentionYears) {
            this(accountRequestId, sourceSystemId, legacyMemberId, issueSeq, retentionYears, null);
        }
    }

    // 정수 0, 참, 정정 참조를 문자열·숫자·불리언 사이의 자동 변환 없이 검사한다.
    public record EmptyRosterEvidence(
            String tenantId,
            String legacyOrgId,
            String rosterId,
            String sourceVersion,
            @Nullable Object eligibleCount,
            @Nullable String verifiedAt,
            String finalId) {}

    public record Correction(
            String migrationId,
            @Nullable String previousId,
            @Nullable String sourceVersion,
            @Nullable Object checkCompleted,
            @Nullable Object correctionRef) {}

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
            String registration,
            @Nullable String version,
            @Nullable String current,
            @Nullable String previous,
            @Nullable Integer years,
            boolean linked,
            boolean verified,
            InitialRetentionEvidence.@Nullable Decision initial) {}

    @Transactional
    public Result execute(String tenant, Command c) {
        validate(c);
        var ids = c.members().stream().map(Member::accountRequestId).toList();
        close.scope(tenant, c.legacyOrgId(), c.migrationRef(), ids);
        var waitingPhones = lockWaitingPhones(tenant, ids, c);
        var sources = close.lockSources(tenant, ids, waitingPhones);
        if (!sources.isEmpty())
            jdbc.sql("""
            SELECT request_id FROM migration_request WHERE tenant_id=:tenant AND source_id IN (:sources)
            ORDER BY source_id,request_id FOR UPDATE
            """)
                    .param("tenant", tenant)
                    .param("sources", sources.keySet())
                    .query(String.class)
                    .list();
        var periods = periods(tenant, c, ids);
        var replies = new ArrayList<Reply>();
        for (var m : c.members()) {
            var p = periods.get(m.accountRequestId());
            var s = p == null ? null : sources.get(p.source());
            if (s == null || p == null) {
                replies.add(reject(m, "NOT_FOUND"));
                continue;
            }
            if (!s.system().equals(m.sourceSystemId()) || !Objects.equals(s.issue(), m.issueSeq())) {
                replies.add(reject(m, "REF_MISMATCH"));
                continue;
            }
            String key;
            try {
                key = precheck.sourceKey(tenant, m.sourceSystemId(), m.legacyMemberId());
            } catch (BusinessException unavailable) {
                replies.add(held(m, "SOURCE_UNAVAILABLE"));
                continue;
            }
            replies.add(s.key().equals(key) ? apply(tenant, c, m, s, p) : reject(m, "REF_MISMATCH"));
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
                    || (c.emptyRosterEvidence() != null && m.correctionHistory() != null)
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
    private List<String> lockWaitingPhones(String tenant, List<String> ids, Command command) {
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
        if (numbers.isEmpty()) return List.of();
        var version = data.version("phone");
        return numbers.stream()
                .distinct()
                .sorted(Comparator.comparing(number -> data.digest("phone", version, number)))
                .map(phones::lock)
                .map(SignupPhones.Phone::key)
                .toList();
    }

    private Map<String, Period> periods(String tenant, Command c, List<String> ids) {
        var evidence = InitialRetentionEvidence.check(jdbc, tenant, c);
        var result = new HashMap<String, Period>();
        jdbc.sql("""
            WITH registered AS (
                SELECT request_id,source_id FROM migration_request WHERE tenant_id=:tenant
                    AND migration_id=:migration AND request_id IN (:ids) AND status<>'RECEIVED'
                UNION SELECT request_id,source_id FROM migration_receipt WHERE tenant_id=:tenant
                    AND migration_id=:migration AND request_id IN (:ids)
                    AND first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH' AND first_result<>'REJECTED'
            )
            SELECT r.request_id,s.source_id,s.retention_source_version,s.retention_final_id,
                s.retention_previous_id,s.retention_years,a.status<>'FIRST_LOGIN',
                EXISTS(SELECT FROM migration_check c JOIN migration_match m USING(tenant_id,check_id)
                    JOIN migration_scope b ON b.tenant_id=c.tenant_id AND b.legacy_org_id=c.legacy_org_id
                    WHERE c.tenant_id=:tenant AND c.legacy_org_id=:org AND c.status='DONE'
                      AND c.snapshot_version=:version AND c.migration_id=:current
                      AND b.migration_id=:previous AND m.source_id=s.source_id),
                coalesce(q.request_id,r.request_id)
            FROM registered r JOIN migration_source s ON s.tenant_id=:tenant AND s.source_id=r.source_id
            LEFT JOIN account a ON a.account_id=s.account_id
            -- 지연 대조와 그 재전송에서만 중복 접수를 원 등록에 연결한다.
            LEFT JOIN migration_request q ON q.tenant_id=s.tenant_id AND q.source_id=s.source_id
              AND q.migration_id=:migration AND q.original_request_id IS NULL AND q.final_result IS NOT NULL
              AND q.account_id=s.account_id AND q.status='REGISTERED' AND a.status='ACTIVE'
              AND (s.retention_years IS NULL OR s.retention_rechecked_at IS NOT NULL)
            WHERE q.request_id IS NULL OR q.request_id=r.request_id OR EXISTS (
              SELECT FROM migration_receipt h JOIN migration_check c USING(tenant_id,check_id)
              JOIN migration_match mm USING(tenant_id,check_id,source_id)
              WHERE h.tenant_id=q.tenant_id AND h.migration_id=q.migration_id AND h.source_id=q.source_id
                AND h.request_id=r.request_id AND h.check_id=q.check_id AND h.closed_at IS NULL
                AND h.first_result<>'REJECTED' AND h.first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH'
                AND c.status='DONE' AND c.legacy_org_id=:org AND (c.migration_id IS NULL OR c.migration_id=:migration)
                AND mm.result='CLEAR' AND mm.input_hash=q.input_hash AND mm.member_ref_hash=h.member_ref_hash
                AND NOT EXISTS (SELECT FROM migration_request b WHERE b.request_id=h.request_id))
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
                                r.getString(9),
                                r.getString(3),
                                r.getString(4),
                                r.getString(5),
                                r.getObject(6, Integer.class),
                                r.getBoolean(7),
                                r.getBoolean(8),
                                evidence.get(r.getString(1)))))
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
        if (p.linked() && p.current() != null) return reject(m, "ALREADY_LINKED");
        if (c.finalId().equals(p.current())
                || c.finalId().equals(p.previous())
                || c.sourceVersion().equals(p.version())) return reject(m, "VERSION_CONFLICT");
        if (p.current() == null && p.initial() != null) {
            if (p.initial() != InitialRetentionEvidence.Decision.READY)
                return held(m, p.initial().name());
            if (p.linked()) {
                InitialRetentionEvidence.bind(jdbc, tenant, s.id(), p.registration(), c, m);
                var reply = afterFirstLogin(tenant, c, m, s, p);
                InitialRetentionEvidence.clear(jdbc);
                return reply;
            }
        } else {
            boolean follows = p.current() == null
                    ? c.migrationRef().equals(c.previousId())
                            || c.migrationRef().equals(c.finalId())
                    : c.previousId().equals(p.current());
            if (!follows) return held(m, "PREVIOUS_MISMATCH");
            if (p.linked()) return afterFirstLogin(tenant, c, m, s, p);
            if (!p.verified()) return held(m, "VERSION_NOT_READY");
        }
        jdbc.sql("""
            UPDATE migration_source SET retention_years=?,retention_final_id=?,retention_previous_id=?,retention_source_version=?
            WHERE tenant_id=? AND source_id=?
            """)
                .params(m.retentionYears(), c.finalId(), c.previousId(), c.sourceVersion(), tenant, s.id())
                .update();
        if (!close.expire(tenant, s.id()) && s.owner() == null) links.afterRetention(tenant, s.id());
        return success(c, m, "APPLIED");
    }

    private record Late(
            String id,
            String decision,
            long phone,
            @Nullable Long name,
            @Nullable Long birth) {}

    private Reply afterFirstLogin(String tenant, Command c, Member m, CloseMigration.Source s, Period period) {
        String owner = Objects.requireNonNull(s.owner());
        // 가입 당시 원천 장애 복구와 달리 이 시각으로 기한·완료·통지를 함께 판정한다.
        Instant at = jdbc.sql("SELECT clock_timestamp()")
                .query(Timestamp.class)
                .single()
                .toInstant();
        var late = decision(tenant, c, m, s, period, at);
        if (late == null) return reject(m, "ALREADY_LINKED");
        if (!period.verified() && period.initial() != InitialRetentionEvidence.Decision.READY)
            return held(m, "VERSION_NOT_READY");
        if (late.decision().equals("EXPIRED")) return save(tenant, c, m, s, owner, at, late);
        Runnable restore = null;
        try {
            data.requireMigrationKeys(late.phone(), late.name(), late.birth());
            if (late.decision().equals("RECHECK_KEYS"))
                restore = lateKeys.align(tenant, s.id(), owner, late.id(), late.phone(), late.name(), late.birth());
        } catch (BusinessException unavailable) {
            return held(m, "SOURCE_UNAVAILABLE");
        }
        if (restore == null) return checked(tenant, c, m, s, owner, at, late);
        try {
            return checked(tenant, c, m, s, owner, at, decision(tenant, c, m, s, period, at));
        } finally {
            restore.run();
        }
    }

    private @Nullable Late decision(
            String tenant, Command c, Member m, CloseMigration.Source s, Period period, Instant at) {
        return jdbc.sql("""
            SELECT r.request_id,d.decision,mm.phone_key_version,mm.identity_key_version,mm.birth_date_key_version
            FROM late_retention_decision(?,?,?,?,?,?,?) d
            JOIN migration_request r ON r.request_id=d.request_id
            LEFT JOIN migration_match mm USING(tenant_id,source_id,check_id)
            WHERE r.tenant_id=? AND r.migration_id=? AND r.account_id=? AND r.request_id=?
            """)
                .params(
                        tenant,
                        s.id(),
                        c.finalId(),
                        c.previousId(),
                        c.sourceVersion(),
                        m.retentionYears(),
                        Timestamp.from(at),
                        tenant,
                        c.migrationRef(),
                        Objects.requireNonNull(s.owner()),
                        period.registration())
                .query((r, n) -> new Late(
                        r.getString(1),
                        r.getString(2),
                        r.getLong(3),
                        r.getObject(4, Long.class),
                        r.getObject(5, Long.class)))
                .optional()
                .orElse(null);
    }

    private Reply checked(
            String tenant,
            Command c,
            Member m,
            CloseMigration.Source s,
            String owner,
            Instant at,
            @Nullable Late late) {
        if (late == null
                || !Set.of("MATCH", "NAME_MISMATCH", "BIRTH_DATE_MISMATCH").contains(late.decision()))
            return held(m, "SOURCE_UNAVAILABLE");
        return save(tenant, c, m, s, owner, at, late);
    }

    private Reply save(
            String tenant, Command c, Member m, CloseMigration.Source s, String owner, Instant at, Late late) {
        if (jdbc.sql("""
            UPDATE migration_source SET retention_years=?,retention_final_id=?,retention_previous_id=?,
              retention_source_version=?,retention_rechecked_at=?
            WHERE tenant_id=? AND source_id=? AND account_id=? AND NOT is_closed AND retention_years IS NULL
            """)
                        .params(
                                m.retentionYears(),
                                c.finalId(),
                                c.previousId(),
                                c.sourceVersion(),
                                Timestamp.from(at),
                                tenant,
                                s.id(),
                                owner)
                        .update()
                != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
        switch (late.decision()) {
            case "EXPIRED" -> close.expireAfterFirstLogin(tenant, s.id(), owner, at);
            case "MATCH" -> registrations.completeRegion(owner, tenant, List.of(late.id()), at);
            default -> {
                // 기간 지연 불일치는 API-ACC-62로 확인한다. EV-ACC-13은 발행하지 않는다.
                if (jdbc.sql("""
                    UPDATE migration_request SET hold_reason=?,held_at=?
                    WHERE tenant_id=? AND source_id=? AND account_id=? AND request_id=?
                      AND status='REGISTERED' AND first_login_event_id IS NULL AND hold_reason IS NULL
                    """)
                                .params(late.decision(), Timestamp.from(at), tenant, s.id(), owner, late.id())
                                .update()
                        != 1) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            }
        }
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
