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
        if (!environment.getProperty("moduta.account.migration.intake-enabled", Boolean.class, false))
            throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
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
        if (!topics.topics().contains("first-login-completed-region-" + tenant))
            throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
        require(c.memberDataRef() != null && !c.memberDataRef().isBlank());
        String hash = data.digest(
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
        var completed = completed(tenant, c, hash);
        if (completed.isPresent()) return completed.get();
        requireIntake();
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

    // 검사 결과는 저장한 판에만 재사용한다. 목록이 남아 있으면 회원·객체·내용의 교체도 검사한다.
    private Optional<Result> completed(String tenant, Command c, String hash) {
        var id = jdbc.sql("""
                SELECT c.check_id,c.request_hash,f.is_ready_confirmed AND f.ended_at IS NULL
                FROM migration_check c JOIN tenant_followup f USING(tenant_id)
                WHERE c.tenant_id=? AND c.legacy_org_id=? AND c.snapshot_version=?
                  AND c.status='DONE' AND c.request_hash IS NOT NULL
                """)
                .params(tenant, c.legacyOrgId(), c.sourceVersion())
                .query((rs, n) -> {
                    require(hash.equals(rs.getString(2)));
                    if (!rs.getBoolean(3)) throw ACC_MIGRATION_SOURCE_UNAVAILABLE.failure();
                    return rs.getString(1);
                })
                .optional();
        if (id.isEmpty()) return Optional.empty();
        String check = id.get();
        // 판의 요청 대조값만 채워진 종전 검사도 전체 목록과 회원 파일을 다시 검증한다.
        if (jdbc.sql("""
                SELECT EXISTS (SELECT FROM migration_match
                    WHERE tenant_id=? AND check_id=? AND member_ref_hash IS NULL)
                """).params(tenant, check).query(Boolean.class).single()) return Optional.empty();
        MigrationFiles.Manifest manifest = null;
        try {
            manifest = files.manifest(tenant, c.memberDataRef());
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ACC_MIGRATION_SOURCE_UNAVAILABLE) throw ex;
        }
        if (manifest != null) {
            validateManifest(c, manifest);
            var previous = fingerprints(tenant, check);
            require(previous.size() == manifest.members().size());
            for (var e : manifest.members()) {
                require(e != null
                        && valid(e.sourceSystemId())
                        && valid(e.legacyMemberId())
                        && e.memberDataRef() != null
                        && e.sha256() != null
                        && previous.remove(new Fingerprint(
                                e.sourceSystemId(),
                                sourceKey(tenant, e.sourceSystemId(), e.legacyMemberId()),
                                e.issueSeq(),
                                input(tenant, e.memberDataRef(), e.sha256()))));
            }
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
        return Optional.of(new Result(check, "DONE", c.sourceVersion(), problems));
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
            SELECT tenant_id,?,service_opened_at+interval '3 years' FROM tenant_followup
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
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version,request_hash)
            VALUES (?,?,?,?,?,'DONE',?,?) ON CONFLICT (tenant_id,legacy_org_id,snapshot_version)
            DO UPDATE SET request_hash=excluded.request_hash WHERE migration_check.closure_ref=excluded.closure_ref
            AND (migration_check.request_hash IS NULL OR migration_check.request_hash=excluded.request_hash)
            AND migration_check.service_name=excluded.service_name AND migration_check.status='DONE' RETURNING check_id
            """)
                .params(
                        numbers.next(),
                        tenant,
                        c.legacyOrgId(),
                        c.serviceName(),
                        c.closureRef(),
                        c.sourceVersion(),
                        hash)
                .query(String.class)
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
        for (Row row : rows) {
            var e = row.entry();
            String verdict = row.problem() != null
                    ? row.problem()
                    : counts.getOrDefault(row.phone(), 0) > 1 ? "DUPLICATE" : "CLEAR";
            if (!"CLEAR".equals(verdict))
                problems.add(new Problem(e.sourceSystemId(), e.legacyMemberId(), e.issueSeq(), verdict));
            var source = jdbc.sql("""
                SELECT source_id FROM migration_source WHERE tenant_id=? AND source_system_id=?
                AND legacy_member_key=? AND issue_round IS NOT DISTINCT FROM ? FOR UPDATE
                """)
                    .param(tenant)
                    .param(e.sourceSystemId())
                    .param(row.sourceKey())
                    .param(e.issueSeq())
                    .query(String.class)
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
                        return id;
                    });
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
