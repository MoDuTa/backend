package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.migration.MigrationFiles;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-29 이관 회원 일괄 등록. 기관 전체 검사에서는 계정이나 번호 점유를 만들지 않는다. */
@Service
@RequiredArgsConstructor
public class PrecheckMigration {
    private final MigrationFiles files;
    private final Environment environment;
    private final com.moduta.common.event.outbox.OutboxProperties topics;
    private final PersonalData data;
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final TransactionTemplate tx;

    public record Command(
            String legacyOrgId,
            String serviceName,
            String closureRef,
            Instant closureConfirmedAt,
            String sourceVersion,
            String migrationRef,
            List<String> sourceSystemIds,
            String memberDataRef) {}

    public record Problem(
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String reason) {}

    public record Result(String checkId, String status, String sourceVersion, List<Problem> duplicates) {}

    record Fingerprint(
            String system, String sourceKey, @Nullable String issue, String hash) {}

    record Row(
            MigrationFiles.Entry entry,
            MigrationFiles.Member member,
            String sourceKey,
            @Nullable String phone,
            @Nullable String problem) {
        @Override
        public String toString() {
            return "Row[redacted]";
        }
    }

    static void require(boolean valid) {
        if (!valid) throw ACC_MIGRATION_SCOPE_MISMATCH.failure();
    }

    static boolean valid(String id) {
        return id != null && !id.isBlank() && id.length() <= 40;
    }

    String sourceKey(String tenant, String system, String legacy) {
        return data.digest("migration", 1, "SOURCE", tenant, system, legacy);
    }

    String input(String tenant, String ref, String checksum) {
        return data.digest("migration", 1, "MEMBER", tenant, ref, checksum);
    }

    static @Nullable String optional(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    // 새 상태를 처리할 수 있는 판의 배포를 먼저 확인한다. 접수를 꺼도 완료 결과와 기존 요청은 처리한다.
    void requireIntake() {
        if (!intakeEnabled()) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
    }

    boolean intakeEnabled() {
        return environment.getProperty("moduta.account.migration.intake-enabled", Boolean.class, false);
    }

    public Result execute(String tenant, Command c) {
        require(valid(c.legacyOrgId())
                && c.legacyOrgId().matches("[A-Z0-9_]+")
                && valid(c.sourceVersion())
                && valid(c.migrationRef())
                && valid(c.closureRef())
                && c.closureConfirmedAt() != null
                && c.serviceName() != null
                && !c.serviceName().isBlank()
                && c.serviceName().length() <= 100
                && c.sourceSystemIds() != null
                && !c.sourceSystemIds().isEmpty()
                && c.sourceSystemIds().stream().allMatch(x -> valid(x) && x.matches("[A-Z0-9_]+")));
        if (!topics.topics().contains("first-login-completed-region-" + tenant)
                || !topics.topics().contains("withdrawal-confirmed-region-" + tenant))
            throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        require(c.memberDataRef() != null && !c.memberDataRef().isBlank());
        String hash = requestHash(tenant, c);
        var completed = completed(tenant, c, hash);
        if (completed.isPresent()) return completed.get();
        requireIntake();
        return inspect(tenant, c, hash);
    }

    private String requestHash(String tenant, Command c) {
        return data.digest(
                "migration",
                1,
                "PRECHECK",
                tenant,
                c.legacyOrgId(),
                c.serviceName(),
                c.closureRef(),
                c.closureConfirmedAt().toString(),
                c.sourceVersion(),
                c.migrationRef(),
                String.join(",", c.sourceSystemIds().stream().sorted().toList()),
                c.memberDataRef());
    }

    // E2. 새 등록을 시작하므로 결과 재조회와 달리 목록을 생략할 수 없다.
    boolean unchanged(String tenant, RegisterMigration.Command batch, String check, String ref) {
        int records = ref.lastIndexOf("/records/");
        if (records < 0) return false;
        String location = ref.substring(0, records) + "/manifest.json";
        var manifest = files.manifest(tenant, location);
        if (manifest.sourceSystemIds() == null
                || manifest.sourceSystemIds().stream().anyMatch(Objects::isNull)) return false;
        var c = new Command(
                batch.legacyOrgId(),
                batch.serviceName(),
                batch.closureRef(),
                batch.closureConfirmedAt(),
                batch.sourceVersion(),
                batch.migrationRef(),
                manifest.sourceSystemIds(),
                location);
        validateManifest(c, manifest);
        if (!jdbc.sql("""
                SELECT EXISTS(SELECT FROM migration_check WHERE tenant_id=? AND check_id=? AND status='DONE'
                    AND migration_id=? AND request_hash=? AND NOT is_replay_purged)
                """)
                .params(tenant, check, c.migrationRef(), requestHash(tenant, c))
                .query(Boolean.class)
                .single()) return false;
        // 목록과 대조가 끝난 경로만 연다. 목록은 그대로 두고 다른 회원의 객체만 교체한 경우도 제외한다.
        if (!matches(tenant, check, manifest)) return false;
        for (var e : manifest.members()) {
            if (!files.member(tenant, e.memberDataRef()).checksum().equals(e.sha256())) return false;
        }
        return true;
    }

    private Result inspect(String tenant, Command c, String hash) {
        var manifest = files.manifest(tenant, c.memberDataRef());
        var systems = validateManifest(c, manifest);
        var directory = c.memberDataRef().substring(0, c.memberDataRef().lastIndexOf('/') + 1);
        var seen = new HashSet<List<String>>();
        var counts = new HashMap<String, Integer>();
        var rows = new ArrayList<Row>();
        for (var e : manifest.members()) {
            require(e != null
                    && systems.contains(e.sourceSystemId())
                    && valid(e.legacyMemberId())
                    && (e.issueSeq() == null || valid(e.issueSeq()))
                    && e.memberDataRef() != null
                    && e.memberDataRef().startsWith(directory)
                    && seen.add(List.of(e.sourceSystemId(), e.legacyMemberId(), Objects.toString(e.issueSeq(), ""))));
            var file = files.member(tenant, e.memberDataRef());
            var member = file.member();
            require(file.checksum().equals(e.sha256())
                    && e.sourceSystemId().equals(member.sourceSystemId())
                    && e.legacyMemberId().equals(member.legacyMemberId())
                    && Objects.equals(e.issueSeq(), member.issueSeq()));
            String phone = null, problem = null;
            try {
                phone = AccountInputs.phone(member.phone());
                counts.merge(phone, 1, Integer::sum);
                if (optional(member.birthDate()) != null) AccountInputs.birthDate(member.birthDate());
            } catch (BusinessException ex) {
                problem = phone == null ? "INVALID" : "BIRTH_DATE_INVALID";
            }
            rows.add(new Row(e, member, sourceKey(tenant, e.sourceSystemId(), e.legacyMemberId()), phone, problem));
        }
        rows.sort(Comparator.comparing(Row::sourceKey));
        return tx.execute(s -> save(tenant, c, rows, counts, hash));
    }

    private record CompletedCheck(String id, boolean purged, boolean needsFiles, boolean missingId) {}

    // 검사 결과는 저장한 판에만 재사용한다. 목록이 남아 있으면 회원·객체·내용의 교체도 검사한다.
    private Optional<Result> completed(String tenant, Command c, String hash) {
        var prior = jdbc.sql("""
                SELECT c.check_id,c.request_hash,f.is_ready_confirmed,f.ended_at,c.is_replay_purged,
                       EXISTS (SELECT FROM migration_match m WHERE m.tenant_id=c.tenant_id
                           AND m.check_id=c.check_id AND m.member_ref_hash IS NULL),c.migration_id
                FROM migration_check c JOIN tenant_followup f USING(tenant_id)
                WHERE c.tenant_id=? AND c.legacy_org_id=? AND c.snapshot_version=? AND c.status='DONE'
                """)
                .params(tenant, c.legacyOrgId(), c.sourceVersion())
                .query((rs, n) -> {
                    String stored = rs.getString(2);
                    if (stored != null) require(hash.equals(stored));
                    if (rs.getTimestamp(4) != null) throw ACC_TENANT_ENDED.failure();
                    boolean purged = rs.getBoolean(5);
                    if (!purged && !rs.getBoolean(3)) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
                    return new CompletedCheck(
                            rs.getString(1),
                            purged,
                            stored == null || rs.getBoolean(6),
                            stored != null && rs.getString(7) == null);
                })
                .optional();
        if (prior.isEmpty()) return Optional.empty();
        var check = prior.get();
        // 대조 행이 일부 파기된 판에서도 요청 해시가 증명하는 번호만 보충해 다른 원천의 기간 반영 근거를 유지한다.
        if (check.missingId()) {
            jdbc.sql("""
                UPDATE migration_check SET migration_id=? WHERE tenant_id=? AND check_id=?
                  AND request_hash=? AND migration_id IS NULL
                """).params(c.migrationRef(), tenant, check.id(), hash).update();
        }
        if (check.purged()) throw ACC_MIGRATION_REPLAY_PURGED.failure();
        if (check.needsFiles()) return Optional.empty();
        MigrationFiles.Manifest manifest = null;
        try {
            manifest = files.manifest(tenant, c.memberDataRef());
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ACC_MIGRATION_SOURCE_UNAVAILABLE) throw ex;
        }
        var available = manifest;
        return Optional.of(tx.execute(ignored -> replay(tenant, c, hash, check.id(), available)));
    }

    private Result replay(
            String tenant, Command c, String hash, String check, MigrationFiles.@Nullable Manifest manifest) {
        // 목록 읽기 중에 파기가 끝날 수 있다. 검사 행을 잠가 대조 행 삭제와 파기 표시가 함께 보이게 한다.
        var purged = jdbc.sql("""
            SELECT c.is_replay_purged FROM migration_check c JOIN tenant_followup f USING(tenant_id)
            WHERE c.tenant_id=? AND c.check_id=? AND c.status='DONE' AND c.request_hash=?
              AND f.is_ready_confirmed AND f.ended_at IS NULL
            FOR UPDATE OF c FOR SHARE OF f
            """)
                .params(tenant, check, hash)
                .query(Boolean.class)
                .optional()
                .orElseThrow(ACC_MIGRATION_SOURCE_UNAVAILABLE::failure);
        if (purged) throw ACC_MIGRATION_REPLAY_PURGED.failure();
        if (manifest != null) {
            validateManifest(c, manifest);
            require(matches(tenant, check, manifest));
        }
        var problems = jdbc.sql("""
                SELECT s.source_system_id,s.source_id,s.legacy_member_cipher,s.issue_round,m.result
                FROM migration_match m JOIN migration_source s USING(tenant_id,source_id)
                WHERE m.tenant_id=? AND m.check_id=? AND m.result<>'CLEAR'
                ORDER BY s.legacy_member_key
                """)
                .params(tenant, check)
                .query((rs, n) -> {
                    byte[] legacy = rs.getBytes(3);
                    if (legacy == null) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
                    return new Problem(
                            rs.getString(1),
                            data.open("migration_source", rs.getString(2), "legacy_member_cipher", legacy),
                            rs.getString(4),
                            rs.getString(5));
                })
                .list();
        return new Result(check, "DONE", c.sourceVersion(), problems);
    }

    private static Set<String> validateManifest(Command c, MigrationFiles.Manifest manifest) {
        var systems = new HashSet<>(c.sourceSystemIds());
        require(c.legacyOrgId().equals(manifest.legacyOrgId())
                && c.sourceVersion().equals(manifest.sourceVersion())
                && manifest.sourceSystemIds() != null
                && systems.size() == c.sourceSystemIds().size()
                && manifest.sourceSystemIds().size() == systems.size()
                && systems.equals(new HashSet<>(manifest.sourceSystemIds()))
                && manifest.members() != null
                && !manifest.members().isEmpty());
        return systems;
    }

    private boolean matches(String tenant, String check, MigrationFiles.Manifest manifest) {
        var previous = fingerprints(tenant, check);
        if (previous.size() != manifest.members().size()) return false;
        for (var e : manifest.members()) {
            if (e == null
                    || !valid(e.sourceSystemId())
                    || !valid(e.legacyMemberId())
                    || e.memberDataRef() == null
                    || e.sha256() == null
                    || !previous.remove(new Fingerprint(
                            e.sourceSystemId(),
                            sourceKey(tenant, e.sourceSystemId(), e.legacyMemberId()),
                            e.issueSeq(),
                            input(tenant, e.memberDataRef(), e.sha256())))) return false;
        }
        return true;
    }

    private Set<Fingerprint> fingerprints(String tenant, String check) {
        return new HashSet<>(jdbc.sql("""
                SELECT s.source_system_id,s.legacy_member_key,s.issue_round,m.input_hash
                FROM migration_match m JOIN migration_source s USING(tenant_id,source_id)
                WHERE m.tenant_id=? AND m.check_id=?
                """)
                .params(tenant, check)
                .query((r, n) -> new Fingerprint(r.getString(1), r.getString(2), r.getString(3), r.getString(4)))
                .list());
    }

    private Result save(String tenant, Command c, List<Row> rows, Map<String, Integer> counts, String hash) {
        long v = jdbc.sql("SELECT key_version FROM phone_key_epoch FOR SHARE")
                .query(Long.class)
                .single();
        if (v != data.version("phone")) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        if (jdbc.sql("""
            INSERT INTO migration_agency(tenant_id,legacy_org_id,retention_until)
            SELECT tenant_id,?,migration_deadline(service_opened_at,3) FROM tenant_followup
            WHERE tenant_id=? AND is_ready_confirmed AND ended_at IS NULL FOR SHARE
            ON CONFLICT (tenant_id,legacy_org_id) DO UPDATE
            SET retention_until=coalesce(migration_agency.retention_until,excluded.retention_until)
            """).params(c.legacyOrgId(), tenant).update() != 1)
            throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        require(jdbc.sql("""
            INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES (?,?,?)
            ON CONFLICT (tenant_id,migration_id) DO UPDATE SET legacy_org_id=excluded.legacy_org_id
            WHERE migration_scope.legacy_org_id=excluded.legacy_org_id
            """).params(tenant, c.migrationRef(), c.legacyOrgId()).update() == 1);
        var check = jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version,request_hash,migration_id)
            VALUES (?,?,?,?,?,'DONE',?,?,?) ON CONFLICT (tenant_id,legacy_org_id,snapshot_version)
            DO UPDATE SET request_hash=excluded.request_hash,migration_id=excluded.migration_id WHERE migration_check.closure_ref=excluded.closure_ref
            AND (migration_check.migration_id IS NULL OR migration_check.migration_id=excluded.migration_id)
            AND (migration_check.request_hash IS NULL OR migration_check.request_hash=excluded.request_hash)
            AND migration_check.service_name=excluded.service_name AND migration_check.status='DONE' RETURNING check_id,is_replay_purged
            """)
                .params(
                        numbers.next(),
                        tenant,
                        c.legacyOrgId(),
                        c.serviceName(),
                        c.closureRef(),
                        c.sourceVersion(),
                        hash,
                        c.migrationRef())
                .query((r, n) -> {
                    if (r.getBoolean(2)) throw ACC_MIGRATION_REPLAY_PURGED.failure();
                    return r.getString(1);
                })
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        var problems = new ArrayList<Problem>();
        var previous = fingerprints(tenant, check);
        if (!previous.isEmpty()) {
            require(previous.size() == rows.size());
            for (var row : rows) {
                var e = row.entry();
                require(previous.contains(new Fingerprint(
                        e.sourceSystemId(),
                        row.sourceKey(),
                        e.issueSeq(),
                        input(tenant, e.memberDataRef(), e.sha256()))));
            }
        }
        record Source(String id, boolean closed) {}
        for (Row row : rows) {
            var e = row.entry();
            String verdict = row.problem() != null
                    ? row.problem()
                    : counts.getOrDefault(row.phone(), 0) > 1 ? "DUPLICATE" : "CLEAR";
            if (!"CLEAR".equals(verdict))
                problems.add(new Problem(e.sourceSystemId(), e.legacyMemberId(), e.issueSeq(), verdict));
            var registration = jdbc.sql("""
                SELECT source_id,is_closed FROM migration_source WHERE tenant_id=? AND source_system_id=?
                AND legacy_member_key=? AND issue_round IS NOT DISTINCT FROM ? FOR UPDATE
                """)
                    .param(tenant)
                    .param(e.sourceSystemId())
                    .param(row.sourceKey())
                    .param(e.issueSeq())
                    .query((r, n) -> new Source(r.getString(1), r.getBoolean(2)))
                    .optional()
                    .orElseGet(() -> {
                        String id = numbers.next();
                        jdbc.sql("""
                        INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,issue_round,legacy_member_cipher)
                        VALUES(?,?,?,?,?,?)
                        """)
                                .param(id)
                                .param(tenant)
                                .param(e.sourceSystemId())
                                .param(row.sourceKey())
                                .param(e.issueSeq())
                                .param(data.seal("migration_source", id, "legacy_member_cipher", e.legacyMemberId()))
                                .update();
                        return new Source(id, false);
                    });
            // 종료한 원천은 후속 판에 다시 들어와도 파기한 대조값을 복원하지 않는다.
            if (registration.closed()) {
                jdbc.sql("""
                    UPDATE migration_check SET is_replay_purged=true WHERE tenant_id=? AND check_id=? AND NOT is_replay_purged
                    """).params(tenant, check).update();
                continue;
            }
            var source = registration.id();
            String name = optional(row.member().name()),
                    birth = optional(row.member().birthDate()),
                    phone = row.phone();
            long iv = data.version("identity"), bv = data.version("birth-date");
            boolean useName = phone != null && name != null,
                    useBirth = phone != null && birth != null && row.problem() == null;
            require(jdbc.sql("""
                INSERT INTO migration_match(check_id,tenant_id,source_id,phone_key,phone_key_version,
                    identity_key,identity_key_version,birth_date_key,birth_date_key_version,result,input_hash,member_ref_hash)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (check_id,source_id) DO UPDATE
                SET member_ref_hash=excluded.member_ref_hash
                WHERE migration_match.input_hash=excluded.input_hash AND migration_match.result=excluded.result
                  AND (migration_match.member_ref_hash IS NULL OR migration_match.member_ref_hash=excluded.member_ref_hash)
                """)
                            .param(check)
                            .param(tenant)
                            .param(source)
                            .param(phone == null ? null : data.digest("phone", v, phone))
                            .param(phone == null ? null : v)
                            .param(
                                    phone != null && name != null
                                            ? data.digest(
                                                    "identity",
                                                    iv,
                                                    "PHONE_NAME",
                                                    phone,
                                                    name.replaceAll("(?U)\\s+", ""))
                                            : null)
                            .param(useName ? iv : null)
                            .param(
                                    phone != null && birth != null && row.problem() == null
                                            ? data.digest("birth-date", bv, "PHONE_BIRTH_DATE", phone, birth)
                                            : null)
                            .param(useBirth ? bv : null)
                            .param(verdict)
                            .param(input(tenant, e.memberDataRef(), e.sha256()))
                            .param(AccountInputs.digest(e.memberDataRef()))
                            .update()
                    == 1);
        }
        return new Result(check, "DONE", c.sourceVersion(), problems);
    }
}
