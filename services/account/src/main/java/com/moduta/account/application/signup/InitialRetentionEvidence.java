package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.InitialRetentionEvidence.Decision.*;
import static com.moduta.account.application.signup.PrecheckMigration.valid;

import com.moduta.account.application.signup.ApplyMigrationRetention.*;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-ACC-29 이관 회원 일괄 등록 P5. 잠근 원천의 최초 기간에만 쓰는 판별 검사 근거. */
final class InitialRetentionEvidence {
    private InitialRetentionEvidence() {}

    enum Decision {
        READY,
        PREVIOUS_MISMATCH,
        VERSION_NOT_READY
    }

    private record Version(String id, String version) {}

    // 지연 판정과 갱신 트리거가 같은 원천·판의 검증 결과만 사용한다. 예외 시 거래와 함께 사라진다.
    static void bind(JdbcClient jdbc, String tenant, String source, String request, Command c, Member m) {
        jdbc.sql("""
            SELECT set_config('moduta.retention_evidence',jsonb_build_array(?,?,?,?,?,?,?,?)::text,true)
            """)
                .params(
                        tenant,
                        source,
                        request,
                        c.migrationRef(),
                        c.finalId(),
                        c.previousId(),
                        c.sourceVersion(),
                        m.retentionYears())
                .query(String.class)
                .single();
    }

    static void clear(JdbcClient jdbc) {
        jdbc.sql("SELECT set_config('moduta.retention_evidence','',true)")
                .query(String.class)
                .single();
    }

    static Map<String, Decision> check(JdbcClient jdbc, String tenant, Command c) {
        var empty = c.emptyRosterEvidence();
        var ids = c.members().stream()
                .filter(m -> empty != null || m.correctionHistory() != null)
                .map(Member::accountRequestId)
                .toList();
        var decisions = new HashMap<String, Decision>();
        if (ids.isEmpty()) return decisions;
        if (empty != null && !validRoster(jdbc, tenant, c, empty)) {
            ids.forEach(id -> decisions.put(id, VERSION_NOT_READY));
            return decisions;
        }

        // 검사 번호까지 등록 요청과 대조한다. 같은 이관 번호를 쓴 다른 판은 등록 근거가 아니다.
        var checked = new HashMap<String, Set<Version>>();
        var registration = new HashMap<String, Version>();
        jdbc.sql("""
            WITH registered AS (
                SELECT request_id,source_id,check_id AS registered_check FROM migration_request
                WHERE tenant_id=:tenant AND migration_id=:migration AND request_id IN (:ids)
                  AND status<>'RECEIVED' AND first_result<>'REJECTED'
                UNION SELECT request_id,source_id,check_id FROM migration_receipt
                WHERE tenant_id=:tenant AND migration_id=:migration AND request_id IN (:ids)
                  AND first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH' AND first_result<>'REJECTED'
            )
            SELECT r.request_id,c.migration_id,c.snapshot_version,c.check_id=r.registered_check
            FROM registered r JOIN migration_match m ON m.tenant_id=:tenant AND m.source_id=r.source_id
            JOIN migration_check c USING(tenant_id,check_id)
            JOIN migration_scope b USING(tenant_id,legacy_org_id,migration_id)
            WHERE c.legacy_org_id=:org AND c.status='DONE'
              AND (NOT :empty OR (c.check_id=r.registered_check
                AND NOT EXISTS (SELECT FROM migration_request q WHERE q.tenant_id=:tenant
                    AND q.source_id=r.source_id AND q.migration_id<>:migration)
                AND NOT EXISTS (SELECT FROM migration_receipt h WHERE h.tenant_id=:tenant
                    AND h.source_id=r.source_id AND h.migration_id<>:migration)))
            """)
                .param("tenant", tenant)
                .param("migration", c.migrationRef())
                .param("ids", ids)
                .param("org", c.legacyOrgId())
                .param("empty", empty != null)
                .query((rs, n) -> {
                    String request = rs.getString(1);
                    var version = new Version(rs.getString(2), rs.getString(3));
                    checked.computeIfAbsent(request, k -> new HashSet<>()).add(version);
                    if (rs.getBoolean(4)) registration.put(request, version);
                    return request;
                })
                .list();

        var current = new Version(c.finalId(), c.sourceVersion());
        for (var m : c.members()) {
            String id = m.accountRequestId();
            var history = m.correctionHistory();
            if (empty != null) {
                decisions.put(id, current.equals(registration.get(id)) ? READY : VERSION_NOT_READY);
            } else if (history != null) {
                decisions.put(id, history(c, history, registration.get(id), checked.getOrDefault(id, Set.of())));
            }
        }
        return decisions;
    }

    private static boolean validRoster(JdbcClient jdbc, String tenant, Command c, EmptyRosterEvidence e) {
        if (!c.finalId().equals(c.migrationRef())
                || !tenant.equals(e.tenantId())
                || !c.legacyOrgId().equals(e.legacyOrgId())
                || !c.previousId().equals(e.rosterId())
                || !c.finalId().equals(e.finalId())
                || !valid(e.sourceVersion())
                || c.sourceVersion().equals(e.sourceVersion())
                || !Integer.valueOf(0).equals(e.eligibleCount())
                || e.verifiedAt() == null) return false;
        try {
            OffsetDateTime.parse(e.verifiedAt());
        } catch (DateTimeParseException invalid) {
            return false;
        }
        // 최초 검증 결과는 integration이 증명한다. 이미 검사한 명단과 모순되면 사용할 수 없다.
        return jdbc.sql("""
                SELECT NOT EXISTS (SELECT FROM migration_scope WHERE tenant_id=? AND migration_id=?)
                   AND NOT EXISTS (SELECT FROM migration_check WHERE tenant_id=? AND legacy_org_id=?
                       AND (migration_id=? OR snapshot_version=?))
                """)
                .params(tenant, e.rosterId(), tenant, c.legacyOrgId(), e.rosterId(), e.sourceVersion())
                .query(Boolean.class)
                .single();
    }

    private static Decision history(
            Command c, List<@Nullable Correction> history, @Nullable Version registered, Set<Version> checked) {
        if (history.isEmpty()) return VERSION_NOT_READY;
        var ids = new HashSet<String>();
        var versions = new HashSet<String>();
        ids.add(c.finalId());
        versions.add(c.sourceVersion());
        boolean ready = checked.contains(new Version(c.finalId(), c.sourceVersion()));
        String last = null;
        for (var step : history) {
            if (step == null || !valid(step.migrationId())) return VERSION_NOT_READY;
            if (last == null) {
                if (!c.migrationRef().equals(step.migrationId())) return PREVIOUS_MISMATCH;
                // 준비본에서 전환한 명단에는 선행 번호만 있다. 정정판 등록이면 둘 다 있다.
                if (step.previousId() != null) {
                    if (!valid(step.previousId()) || !ids.add(step.previousId())) return PREVIOUS_MISMATCH;
                } else if (step.correctionRef() != null) return PREVIOUS_MISMATCH;
            } else {
                if (!last.equals(step.previousId())) return PREVIOUS_MISMATCH;
                ready &= step.correctionRef() != null;
            }
            if (!ids.add(step.migrationId())) return PREVIOUS_MISMATCH;
            // 근거가 부족해도 뒤의 직전 번호 오류까지 먼저 확인한다.
            if (step.sourceVersion() == null || !valid(step.sourceVersion())) {
                ready = false;
            } else {
                if (!versions.add(step.sourceVersion())) return PREVIOUS_MISMATCH;
                var version = new Version(step.migrationId(), step.sourceVersion());
                ready &= checked.contains(version) && (last != null || version.equals(registered));
            }
            ready &= Boolean.TRUE.equals(step.checkCompleted())
                    && (step.correctionRef() == null || (step.correctionRef() instanceof String ref && !ref.isBlank()));
            last = step.migrationId();
        }
        if (!c.previousId().equals(last)) return PREVIOUS_MISMATCH;
        return ready ? READY : VERSION_NOT_READY;
    }
}
