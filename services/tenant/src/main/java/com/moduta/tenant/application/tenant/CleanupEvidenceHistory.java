package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.CleanupQueries.*;
import static com.moduta.tenant.application.tenant.MigrationEvidence.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.port.CleanupPort.End;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 지자체 잠금 아래 시도 발급과 결과 확정만 한다. */
@Component
@RequiredArgsConstructor
class CleanupEvidenceHistory {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DatabaseTime clock;

    record Area(End end, Instant cleaned, int verifyRound, boolean invalidated, boolean switched) {
        LocalDate deadline() {
            return cleaned.atOffset(StatusReservations.KST).toLocalDate();
        }
    }

    record Attempt(Area area, long mileage, long statistics, OptionalLong preservation) {}

    record Batch(Map<Scope, Long> accounts, Map<Target, Long> readbacks, boolean unchanged) {}

    private static final String ELIGIBLE = """
        FROM tenant t JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
        LEFT JOIN rental_handover_check r ON r.tenant_id=t.tenant_id AND r.end_applied_no=h.applied_no
        WHERE t.operation_status='ENDED' AND h.operation_status='ENDED' AND t.termination_type='NORMAL'
          AND t.cleanup_completed_at IS NOT NULL
        """;

    private static final String BEFORE_TEARDOWN = """
          AND NOT EXISTS
            (SELECT FROM infrastructure_job j WHERE j.tenant_id=t.tenant_id AND j.job_type='TEARDOWN')
        """;

    List<String> waiting() {
        return jdbc.sql("SELECT t.tenant_id " + ELIGIBLE + BEFORE_TEARDOWN
                        + " AND (r.switched_at IS NULL OR NOT cutoffs_verified(t.tenant_id)) ORDER BY t.tenant_id")
                .query(String.class)
                .list();
    }

    private Optional<Area> lock(String tenant, boolean starting) {
        jdbc.sql("SELECT tenant_id FROM tenant WHERE tenant_id=? FOR UPDATE")
                .param(tenant)
                .query(String.class)
                .optional();
        return jdbc.sql("""
                SELECT h.applied_no,t.cleanup_completed_at,coalesce(r.verify_round,0),
                    r.invalidated_at IS NOT NULL,r.switched_at IS NOT NULL
                """ + ELIGIBLE + (starting ? BEFORE_TEARDOWN : "") + " AND t.tenant_id=?")
                .param(tenant)
                .query((r, n) -> new Area(
                        new End(tenant, r.getLong(1)),
                        r.getTimestamp(2).toInstant(),
                        r.getInt(3),
                        r.getBoolean(4),
                        r.getBoolean(5)))
                .optional();
    }

    Optional<Attempt> begin(String tenant) {
        return lock(tenant, true)
                .filter(area -> !area.switched()
                        || !jdbc.sql("SELECT cutoffs_verified(?)")
                                .param(tenant)
                                .query(Boolean.class)
                                .single())
                .map(area -> new Attempt(
                        area,
                        pending(tenant, "MILEAGE", "MILEAGE"),
                        pending(tenant, "STATISTICS", "RENTAL"),
                        area.switched() ? OptionalLong.empty() : OptionalLong.of(pending(tenant, "PRESERVE", "ALL"))));
    }

    private long pending(String tenant, String kind, String target) {
        return jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status)
            VALUES(?,?,?,'PENDING') RETURNING check_id
            """).params(tenant, kind, target).query(Long.class).single();
    }

    boolean current(Attempt a) {
        return current(a, null);
    }

    boolean current(Attempt a, @Nullable Batch batch) {
        String tenant = a.area().end().tenantId();
        // 새 실행이 먼저 승인까지 끝냈어도 이전 실행의 미완료 시도는 닫는다.
        var current = lock(tenant, false);
        if (current.isEmpty() || !current.get().end().equals(a.area().end())) return false;
        // 두 종류의 수집 모두 마감 시도 번호를 먼저 발급한다. 원복 뒤에는 switched_at만으로 구분할 수 없다.
        boolean latest =
                jdbc.sql("""
            SELECT check_id=? FROM decommission_check_history
            WHERE tenant_id=? AND check_type='MILEAGE' AND target_key='MILEAGE' ORDER BY check_id DESC LIMIT 1
            """).params(a.mileage(), tenant).query(Boolean.class).single();
        if (latest && current.get().equals(a.area())) return true;

        // 늦은 실행은 자신이 발급한 미완료 시도만 닫는다.
        finish(a, a.mileage(), null, null);
        finish(a, a.statistics(), null, null);
        a.preservation().ifPresent(id -> finish(a, id, null, null));
        if (latest && !a.area().switched()) handover(a, null, null);
        if (batch != null) {
            batch.accounts().values().forEach(id -> finish(a, id, null, null));
            batch.readbacks().values().forEach(id -> finish(a, id, null, null));
        }
        return false;
    }

    void handover(Attempt a, @Nullable String manual, @Nullable String scopes) {
        String tenant = a.area().end().tenantId();
        finish(a, pending(tenant, "HANDOVER", "ALL"), manual, null);
        finish(a, pending(tenant, "HANDOVER", "SCOPES"), scopes, null);
    }

    Optional<Batch> prepare(Attempt a, MigrationEvidence data, boolean force, @Nullable String manual) {
        if (!current(a)) return Optional.empty();
        var end = a.area().end();
        var tenant = end.tenantId();
        Map<Target, Long> readbacks = new LinkedHashMap<>();
        data.lists().forEach((target, list) -> {
            String key = readbackKey(end, target);
            if (!reusable(tenant, key, list) || force) {
                long id = jdbc.sql("""
                    INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref)
                    VALUES (?,'READBACK',?,'PENDING',?) RETURNING check_id
                    """)
                        .params(tenant, key, json.writeValueAsString(list))
                        .query(Long.class)
                        .single();
                readbacks.put(target, id);
            }
        });
        boolean unchanged = !force && readbacks.isEmpty() && manual != null && sameHandover(a, data, manual);
        return Optional.of(new Batch(unchanged ? Map.of() : accounts(end, data), readbacks, unchanged));
    }

    Map<Scope, Long> accounts(End end, MigrationEvidence data) {
        Map<Scope, Long> accounts = new LinkedHashMap<>();
        data.accounts()
                .forEach((scope, account) -> accounts.put(
                        scope,
                        jdbc.sql("""
                INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,end_applied_no,legacy_org_id,migration_id,list_version)
                VALUES (?,'ACCOUNT_PROOF','ACCOUNT','PENDING',?,?,?,nullif(?::bigint,0)) RETURNING check_id
                """)
                                .params(
                                        end.tenantId(),
                                        end.endAppliedNo(),
                                        scope.org(),
                                        scope.migration(),
                                        account.latestVersion())
                                .query(Long.class)
                                .single()));
        return accounts;
    }

    private boolean sameHandover(Attempt a, MigrationEvidence data, String manual) {
        var end = a.area().end();
        boolean matches = jdbc.sql("""
            SELECT count(*) FILTER (WHERE status='PASS' AND checked_at>=?
              AND evidence_ref=CASE target_key WHEN 'ALL' THEN ? WHEN 'SCOPES' THEN ? END)=2
            FROM (SELECT DISTINCT ON (target_key) * FROM decommission_check_history
              WHERE tenant_id=? AND check_type='HANDOVER' ORDER BY target_key,check_id DESC) h
            """)
                .params(Timestamp.from(a.area().cleaned()), manual, scopes(a, data), end.tenantId())
                .query(Boolean.class)
                .single();
        if (!matches) return false;
        return data.accounts().entrySet().stream().allMatch(entry -> {
            var scope = entry.getKey();
            return jdbc.sql("""
                SELECT status='PASS' AND checked_at>=? AND evidence_ref IS NOT DISTINCT FROM ?
                FROM decommission_check_history WHERE tenant_id=? AND check_type='ACCOUNT_PROOF'
                  AND end_applied_no=? AND legacy_org_id=? AND migration_id=? ORDER BY check_id DESC LIMIT 1
                """)
                    .params(
                            Timestamp.from(a.area().cleaned()),
                            fingerprint(end, entry.getValue()),
                            end.tenantId(),
                            end.endAppliedNo(),
                            scope.org(),
                            scope.migration())
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
        });
    }

    // 격리 시험 전용. items는 요청 번호순으로 정렬했고 jsonb로 객체 필드 순서 차이를 없앤다.
    private String fingerprint(End end, Account account) {
        return jdbc.sql("""
            SELECT 'API-ITG-10/API-ACC-77:sha256:' ||
                encode(sha256(convert_to(jsonb_build_array(?,?,?::jsonb,?::jsonb)::text,'UTF8')),'hex')
            """)
                .params(
                        end.tenantId(),
                        end.endAppliedNo(),
                        account.regional().toString(),
                        account.central().toString())
                .query(String.class)
                .single();
    }

    private String readbackKey(End end, Target target) {
        var op = target.operation();
        return jdbc.sql("SELECT jsonb_build_array('MIGRATION',?,?,?,?,?)::text")
                .params(end.endAppliedNo(), target.scope().org(), target.scope().migration(), op.service, op.work)
                .query(String.class)
                .single();
    }

    // 전량 재조회에서 더 높은 판을 확인한 경우도 다음 시도의 하한에 포함한다.
    void changed(Attempt a, Map<Scope, Long> accounts, MigrationEvidence before, MigrationEvidence after) {
        var end = a.area().end();
        after.accounts().forEach((scope, account) -> {
            var id = accounts.get(scope);
            if (id != null && account.latestVersion() > 0)
                jdbc.sql("""
                    UPDATE decommission_check_history SET list_version=greatest(list_version,?)
                    WHERE tenant_id=? AND check_id=? AND status='FAIL'
                    """)
                        .params(account.latestVersion(), end.tenantId(), id)
                        .update();
        });
        after.lists().forEach((target, list) -> {
            var prior = before.lists().get(target);
            if (prior != null && list.version() > prior.version()) {
                jdbc.sql("""
                    INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
                    VALUES (?,'READBACK',?,'FAIL',?,?)
                    """)
                        .params(
                                end.tenantId(),
                                readbackKey(end, target),
                                json.writeValueAsString(list),
                                Timestamp.from(clock.now()))
                        .update();
            }
        });
    }

    private boolean reusable(String tenant, String key, Pending list) {
        // 새 판의 조회에 실패한 뒤에도 이전 판으로 돌아가지 않는다.
        return jdbc.sql("""
            SELECT status,evidence_ref FROM decommission_check_history
            WHERE tenant_id=? AND check_type='READBACK' AND target_key=? ORDER BY check_id DESC LIMIT 1
            """)
                .params(tenant, key)
                .query((r, n) -> {
                    boolean passed = "PASS".equals(r.getString(1));
                    if (r.getString(2) == null) return false;
                    Pending previous;
                    if (passed) {
                        var prior = json.readValue(r.getString(2), Readback.class);
                        previous = new Pending(
                                prior.listVersion(),
                                prior.results().stream()
                                        .map(Result::requestId)
                                        .sorted()
                                        .toList(),
                                prior.tenantEndedUnsentCount());
                    } else previous = json.readValue(r.getString(2), Pending.class);
                    require(list.version() >= previous.version());
                    if (list.version() != previous.version()) return false;
                    require(list.ids().equals(previous.ids()));
                    return passed && list.equals(previous);
                })
                .optional()
                .orElse(false);
    }

    void finish(Attempt a, long id, @Nullable String reference, @Nullable LocalDate deadline) {
        jdbc.sql("""
            UPDATE decommission_check_history SET status=?,checked_at=?,evidence_ref=coalesce(?,evidence_ref),deadline_on=?
            WHERE tenant_id=? AND check_id=? AND status='PENDING'
            """)
                .params(reference == null ? "FAIL" : "PASS", Timestamp.from(clock.now()))
                .param(reference)
                .param(deadline)
                .params(a.area().end().tenantId(), id)
                .update();
    }

    void recordAccount(CleanupLog log, Attempt a, long id, Scope scope, Account account) {
        var end = a.area().end();
        var local = account.regional();
        var central = account.central();
        var guidance = local.path("guidance");
        try {
            validateItems(account);
            long version = number(guidance, "listVersion");
            long total = count(guidance, "totalCount");
            long taken = count(local, "totalCount");
            require(version > 0
                    && version == number(central.path("guidance"), "listVersion")
                    && total == count(central.path("guidance"), "totalCount"));
            // DB의 7종 인수 결과·시각·집합 대조 함수를 재사용하고 요약만 저장한다.
            jdbc.sql("""
                WITH proof AS (
                  SELECT account_proof_matches(?::jsonb,?::jsonb) accepted,
                    guidance_matches(?::jsonb,?::jsonb) AND NOT EXISTS (
                      SELECT FROM decommission_check_history WHERE tenant_id=? AND check_type='ACCOUNT_PROOF'
                      AND end_applied_no=? AND legacy_org_id=? AND migration_id=? AND list_version IS NOT NULL
                      AND (list_version>? OR (list_version=? AND guidance_count<>?))) verified
                )
                UPDATE decommission_check_history SET status=CASE WHEN accepted AND verified THEN 'PASS' ELSE 'FAIL' END,
                  is_handover_verified=accepted,is_list_verified=verified,checked_at=?,handover_count=?,list_version=greatest(list_version,?),
                  guidance_count=?,evidence_ref=? FROM proof WHERE tenant_id=? AND check_id=? AND status='PENDING'
                RETURNING status
                """)
                    .params(
                            local.toString(),
                            central.toString(),
                            guidance.toString(),
                            central.path("guidance").toString(),
                            end.tenantId(),
                            end.endAppliedNo(),
                            scope.org(),
                            scope.migration(),
                            version,
                            version,
                            total,
                            Timestamp.from(clock.now()),
                            taken,
                            version,
                            total,
                            fingerprint(end, account),
                            end.tenantId(),
                            id)
                    .query(String.class)
                    .optional()
                    .filter("FAIL"::equals)
                    .ifPresent(status -> log.report(CleanupLog.Task.ACCOUNT_PROOF, CleanupLog.Reason.MISMATCH));
        } catch (IllegalArgumentException | DateTimeException invalid) {
            log.report(
                    CleanupLog.Task.ACCOUNT_PROOF,
                    invalid instanceof Rejected rejected ? rejected.reason : CleanupLog.Reason.INVALID_RESPONSE);
            finish(a, id, null, null);
        }
    }

    String scopes(Attempt a, MigrationEvidence data) {
        var scopes = data.accounts().keySet().stream()
                .map(s -> List.of(s.org(), s.migration()))
                .toList();
        return jdbc.sql("""
            SELECT jsonb_build_array(?,coalesce(jsonb_agg(x ORDER BY x->>0,x->>1),'[]'::jsonb))::text
            FROM jsonb_array_elements(?::jsonb) x
            """)
                .params(a.area().end().endAppliedNo(), json.writeValueAsString(scopes))
                .query(String.class)
                .single();
    }
}
