package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.*;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.migration.MigrationFiles;
import com.moduta.account.infra.migration.MigrationPassInbox;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-29 이관 회원 일괄 등록. 지역을 추가할 때마다 새 명단을 기존 전국 회원과 대조한다. */
@Service
@RequiredArgsConstructor
public class RegisterMigration {
    private final JdbcClient jdbc;
    private final MigrationFiles files;
    private final PrecheckMigration check;
    private final SignupPhones phones;
    private final MigrationLinks links;
    private final MigrationCorrections corrections;
    private final MigrationMatchKeys keys;
    private final PersonalData data;
    private final Clock clock;
    private final IdempotentExecutor idem;
    private final JsonMapper json;

    public record Member(
            String accountRequestId,
            String sourceSystemId,
            String legacyMemberId,
            @Nullable String issueSeq,
            String memberDataRef,
            @Nullable String previousRequestId) {}

    public record Command(
            String legacyOrgId,
            String serviceName,
            String closureRef,
            Instant closureConfirmedAt,
            String sourceVersion,
            String migrationRef,
            List<Member> members) {}

    public record Outcome(
            String result,
            @Nullable String userId,
            @Nullable Boolean isFirstLoginPending,
            @Nullable Instant firstLoginCompletedAt,
            @Nullable String reason,
            @Nullable String firstRequestId,
            @Nullable Instant firstAcceptedAt) {
        Outcome(
                String result,
                @Nullable String userId,
                @Nullable Boolean isFirstLoginPending,
                @Nullable Instant firstLoginCompletedAt,
                @Nullable String reason,
                @Nullable String firstRequestId) {
            this(result, userId, isFirstLoginPending, firstLoginCompletedAt, reason, firstRequestId, null);
        }

        Outcome accepted(@Nullable Instant at) {
            if (at == null || "REQUEST_CHANGED".equals(reason) || "DATA_REF_MISMATCH".equals(reason)) return this;
            return new Outcome(result, userId, isFirstLoginPending, firstLoginCompletedAt, reason, firstRequestId, at);
        }

        static Outcome held(String reason) {
            return new Outcome("HELD", null, null, null, reason, null);
        }

        static Outcome excluded() {
            return new Outcome("CLOSED", null, null, null, "ORG_EXCLUDED", null);
        }

        static Outcome closed() {
            return new Outcome("CLOSED", null, null, null, "MIGRATION_CLOSED", null);
        }
    }

    public record Result(List<Outcome> outcomes) {}

    record Checked(
            String checkId,
            String source,
            String hash,
            @Nullable String refHash,
            String verdict,
            boolean closed,
            @Nullable String phoneKey,
            long phoneVersion) {}

    record Input(
            Member member,
            Checked checked,
            MigrationFiles.@Nullable MemberFile file,
            @Nullable Outcome rejected,
            @Nullable String lockKey,
            MigrationCorrections.@Nullable Prior prior,
            MigrationPassInbox.@Nullable Proof proof) {
        Input(Member member, Checked checked, @Nullable Outcome rejected) {
            this(member, checked, null, rejected, null, null, null);
        }
    }

    record Owner(String id, String status, String decision) {}

    public Result execute(IdempotencyKey key, Command c) {
        require(key.tenantId() != null
                && valid(c.legacyOrgId())
                && valid(c.migrationRef())
                && valid(c.sourceVersion())
                && c.closureConfirmedAt() != null
                && valid(c.closureRef())
                && c.serviceName() != null
                && !c.serviceName().isBlank()
                && c.members() != null
                && !c.members().isEmpty()
                && c.members().size() <= 500);
        String tenant = Objects.requireNonNull(key.tenantId()).value();
        var replay = idem.find("API-ACC-62", key, c);
        if (replay.isPresent()) return json.convertValue(replay.get().body(), Result.class);
        var inputs = new ArrayList<Input>();
        var evidence = new Evidence();
        var ids = new HashSet<String>();
        for (var member : c.members()) {
            require(member != null
                    && valid(member.accountRequestId())
                    && (member.previousRequestId() == null || valid(member.previousRequestId()))
                    && ids.add(member.accountRequestId())
                    && valid(member.sourceSystemId())
                    && valid(member.legacyMemberId())
                    && member.memberDataRef() != null);
            inputs.add(load(tenant, c, member, evidence));
        }
        // 원문 읽기는 트랜잭션 밖에서 끝내고, 묶음 응답에는 기존 회원번호를 저장하지 않는다.
        var response = idem.execute("API-ACC-62", key, c, () -> {
            lockRequestIds(jdbc, ids);
            // 고객센터 확인과 같은 순서로 일회성 번호를 원천보다 먼저 잠근다.
            inputs.stream()
                    .map(Input::proof)
                    .filter(Objects::nonNull)
                    .map(MigrationPassInbox.Proof::receipt)
                    .distinct()
                    .sorted()
                    .forEach(corrections::lockReceipt);
            // D-ACC-78·79. 완료·철회가 잠금을 먼저 잡았다면 커밋된 뒤 새 문장에서 등록 결과를 읽는다.
            var rechecks = inputs.stream()
                    .filter(i -> i.rejected() == null && (i.file() == null || i.prior() != null))
                    .map(i -> i.checked().source())
                    .distinct()
                    .toList();
            if (!rechecks.isEmpty()) {
                jdbc.sql("""
                    SELECT account_id FROM account WHERE account_id IN (
                        SELECT account_id FROM migration_source WHERE tenant_id=:tenant AND source_id IN (:sources))
                    ORDER BY account_id FOR UPDATE
                    """)
                        .param("tenant", tenant)
                        .param("sources", rechecks)
                        .query(String.class)
                        .list();
            }
            var byId = new HashMap<String, Outcome>();
            inputs.stream()
                    .sorted(Comparator.comparing(Input::lockKey, Comparator.nullsFirst(Comparator.naturalOrder()))
                            .thenComparing(i -> i.checked().source()))
                    .forEach(i -> byId.put(i.member().accountRequestId(), register(tenant, c, i)));
            // 원문을 읽은 뒤 확정된 탈퇴도 포함한다. 대조값 파기 뒤에도 원천별 최초 대기 시각과 탈퇴 근거는 남는다.
            var accepted = new HashMap<String, Instant>();
            var withdrawn = new HashSet<String>();
            jdbc.sql("""
                SELECT source_id,min(created_at) FILTER (WHERE migration_id=:migration
                    AND first_result='WAITING' AND original_request_id IS NULL),bool_or(withdrawal_id IS NOT NULL)
                FROM migration_request WHERE tenant_id=:tenant AND source_id IN (:sources) GROUP BY source_id
                """)
                    .param("tenant", tenant)
                    .param("migration", c.migrationRef())
                    .param(
                            "sources",
                            inputs.stream()
                                    .map(i -> i.checked().source())
                                    .distinct()
                                    .toList())
                    .query(r -> {
                        String source = r.getString(1);
                        var first = r.getTimestamp(2);
                        if (first != null) accepted.put(source, first.toInstant());
                        if (r.getBoolean(3)) withdrawn.add(source);
                    });
            var result = new Result(inputs.stream()
                    .map(i -> {
                        String source = i.checked().source();
                        var outcome = Objects.requireNonNull(byId.get(i.member().accountRequestId()));
                        if ("MIGRATION_CLOSED".equals(outcome.reason()) && withdrawn.contains(source))
                            outcome = new Outcome("CLOSED", null, null, null, "WITHDRAWN", null);
                        return outcome.accepted(accepted.get(source));
                    })
                    .toList());
            return result.outcomes().stream()
                            .anyMatch(o -> "HELD".equals(o.result())
                                    && !"DATA_REF_MISMATCH".equals(o.reason())
                                    && !"NAME_MISMATCH".equals(o.reason())
                                    && !"BIRTH_DATE_MISMATCH".equals(o.reason())
                                    && !"REQUEST_CHANGED".equals(o.reason()))
                    ? IdempotentResponse.temporary(200, result)
                    : IdempotentResponse.confirmed(200, result);
        });
        return json.convertValue(response.body(), Result.class);
    }

    // API-ACC-62·63은 같은 전국 요청 번호를 서로 다른 표에 먼저 기록할 수 있다.
    // 원천을 잠그기 전에 두 경로 모두 같은 순서로 선점하고, 다음 문장에서 상대의 커밋을 확인한다.
    static void lockRequestIds(JdbcClient jdbc, Collection<String> ids) {
        jdbc.sql("""
            SELECT pg_advisory_xact_lock(2963,k)
            FROM (SELECT DISTINCT hashtext(id) k FROM unnest(ARRAY[:ids]::text[]) AS t(id)) keys
            ORDER BY k
            """).param("ids", ids).query().listOfRows();
    }

    private static final class Evidence {
        final Map<String, Boolean> manifests = new HashMap<>();

        @Nullable
        Map<String, MigrationPassInbox.Proof> proofs;
    }

    private Input load(String tenant, Command c, Member x, Evidence evidence) {
        var found = jdbc.sql("""
            SELECT c.check_id,s.source_id,coalesce(m.input_hash,''),coalesce(m.member_ref_hash,proof.member_ref_hash),
                CASE WHEN s.is_closed AND EXISTS (
                    SELECT FROM migration_request r WHERE r.tenant_id=b.tenant_id AND r.source_id=s.source_id
                     AND r.close_type IS NOT NULL AND r.close_reason IS DISTINCT FROM 'RETENTION_EXPIRED'
                    UNION ALL SELECT FROM migration_receipt r WHERE r.tenant_id=b.tenant_id AND r.source_id=s.source_id
                     AND r.close_type IS NOT NULL AND r.close_reason IS DISTINCT FROM 'RETENTION_EXPIRED') THEN 'ORG_EXCLUDED'
                    WHEN s.is_closed AND EXISTS (SELECT FROM migration_request r WHERE r.tenant_id=b.tenant_id
                        AND r.source_id=s.source_id AND (r.close_reason='RETENTION_EXPIRED' OR r.withdrawal_id IS NOT NULL)
                        UNION ALL SELECT FROM migration_receipt r WHERE r.tenant_id=b.tenant_id
                        AND r.source_id=s.source_id AND r.close_reason='RETENTION_EXPIRED') THEN 'MIGRATION_CLOSED'
                    ELSE m.result END,
                s.is_closed OR f.ended_at IS NOT NULL OR coalesce((s.retention_years IS NOT NULL AND f.service_opened_at IS NULL AND g.retention_until<=clock_timestamp()),false)
                    OR coalesce(migration_deadline(f.service_opened_at,s.retention_years)<=clock_timestamp(),false),
                m.phone_key,m.phone_key_version
            FROM migration_scope b JOIN migration_check c USING(tenant_id,legacy_org_id)
            JOIN migration_source s USING(tenant_id)
            JOIN migration_agency g USING(tenant_id,legacy_org_id) JOIN tenant_followup f USING(tenant_id)
            LEFT JOIN migration_match m ON m.tenant_id=b.tenant_id AND m.check_id=c.check_id AND m.source_id=s.source_id
            LEFT JOIN LATERAL (
                SELECT member_ref_hash FROM migration_receipt r WHERE r.tenant_id=b.tenant_id AND r.source_id=s.source_id
                  AND r.check_id=c.check_id AND r.migration_id=b.migration_id AND (r.close_type IS NOT NULL OR EXISTS (
                    SELECT FROM migration_request w WHERE w.tenant_id=r.tenant_id AND w.source_id=r.source_id
                      AND w.withdrawal_id IS NOT NULL)) LIMIT 1
            ) proof ON s.is_closed
            WHERE b.tenant_id=? AND b.migration_id=? AND b.legacy_org_id=? AND c.status='DONE'
            AND (c.migration_id IS NULL OR c.migration_id=b.migration_id)
            AND c.snapshot_version=? AND c.service_name=? AND c.closure_ref=?
            AND (m.source_id IS NOT NULL OR proof.member_ref_hash IS NOT NULL OR
                 (s.is_closed AND EXISTS (SELECT FROM migration_request old
                    WHERE old.tenant_id=b.tenant_id AND old.source_id=s.source_id AND old.migration_id=b.migration_id
                    AND (old.close_type IS NOT NULL OR old.withdrawal_id IS NOT NULL) AND old.check_id IS NULL)))
            AND s.source_system_id=? AND s.legacy_member_key=? AND s.issue_round IS NOT DISTINCT FROM ?
            """)
                .param(tenant)
                .param(c.migrationRef())
                .param(c.legacyOrgId())
                .param(c.sourceVersion())
                .param(c.serviceName())
                .param(c.closureRef())
                .param(x.sourceSystemId())
                .param(check.sourceKey(tenant, x.sourceSystemId(), x.legacyMemberId()))
                .param(x.issueSeq())
                .query((r, n) -> new Checked(
                        r.getString(1),
                        r.getString(2),
                        r.getString(3),
                        r.getString(4),
                        r.getString(5),
                        r.getBoolean(6),
                        r.getString(7),
                        r.getLong(8)))
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        boolean excluded = "ORG_EXCLUDED".equals(found.verdict());
        boolean expired = "MIGRATION_CLOSED".equals(found.verdict());
        if (!((excluded || expired) && found.refHash() == null)
                && !AccountInputs.digest(x.memberDataRef()).equals(found.refHash()))
            return new Input(x, found, Outcome.held("DATA_REF_MISMATCH"));
        if (excluded || expired) {
            boolean changed = jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM migration_request WHERE request_id=:id
                      AND (tenant_id,migration_id,source_id) IS DISTINCT FROM (:tenant,:migration,:source)
                    UNION ALL SELECT FROM migration_receipt WHERE request_id=:id
                      AND (tenant_id,migration_id,source_id,check_id) IS DISTINCT FROM (:tenant,:migration,:source,:check))
                """)
                    .param("id", x.accountRequestId())
                    .param("tenant", tenant)
                    .param("migration", c.migrationRef())
                    .param("source", found.source())
                    .param("check", found.checkId())
                    .query(Boolean.class)
                    .single();
            return new Input(
                    x,
                    found,
                    changed ? Outcome.held("REQUEST_CHANGED") : expired ? Outcome.closed() : Outcome.excluded());
        }
        if (found.closed()) return new Input(x, found, null);
        if (!"CLEAR".equals(found.verdict()))
            return new Input(
                    x,
                    found,
                    switch (found.verdict()) {
                        case "DUPLICATE" -> Outcome.held("PHONE_DUPLICATE");
                        case "INVALID" -> new Outcome("REJECTED", null, null, null, "PHONE_INVALID", null);
                        case "BIRTH_DATE_INVALID" -> Outcome.held("BIRTH_DATE_INVALID");
                        default -> Outcome.held("OWNER_CONFLICT");
                    });
        var existing = stored(tenant, c, x, found);
        if (existing.isPresent()) {
            // 재연결도 신규 등록과 같은 현재 번호 키 순서로 프로필을 잠근다.
            String order = "SOURCE_UNAVAILABLE".equals(existing.get().reason())
                            && x.accountRequestId().equals(existing.get().firstRequestId())
                    ? retryLockKey(tenant, found)
                    : null;
            return new Input(x, found, null, null, order, null, null);
        }
        check.requireIntake();
        var prior = corrections.prior(tenant, c, x, found).orElse(null);
        if ((x.previousRequestId() != null && prior == null) || corrections.missingReference(tenant, x, found)) {
            // 첫 조회와 직전 근거 대조 사이에 다른 요청이 같은 정정을 마쳤을 수 있다.
            if (stored(tenant, c, x, found).isPresent()) return new Input(x, found, null);
            return new Input(x, found, Outcome.held("REQUEST_CHANGED"));
        }
        MigrationPassInbox.Proof proof = null;
        if (prior != null && prior.kind() == MigrationCorrections.Kind.WAITING) {
            if (evidence.proofs == null) evidence.proofs = corrections.proofs(tenant);
            proof = evidence.proofs.get(prior.request());
        }
        try {
            if (prior != null
                    && prior.kind() == MigrationCorrections.Kind.REFERENCE
                    && !evidence.manifests.computeIfAbsent(
                            found.checkId(), id -> check.unchanged(tenant, c, id, x.memberDataRef())))
                return new Input(x, found, Outcome.held("CHECK_MISMATCH"));
            var file = files.member(tenant, x.memberDataRef());
            if (!check.input(tenant, x.memberDataRef(), file.checksum()).equals(found.hash()))
                return new Input(x, found, Outcome.held("CHECK_MISMATCH"));
            String order = data.digest(
                    "phone",
                    data.version("phone"),
                    AccountInputs.phone(file.member().phone()));
            return new Input(x, found, file, null, order, prior, proof);
        } catch (BusinessException ex) {
            return new Input(x, found, Outcome.held("SOURCE_UNAVAILABLE"));
        }
    }

    private @Nullable String retryLockKey(String tenant, Checked match) {
        long version = data.version("phone");
        if (match.phoneVersion() == version) return match.phoneKey();
        var cipher =
                jdbc.sql("""
                SELECT phone_cipher FROM migration_source WHERE tenant_id=? AND source_id=?
                  AND account_id IS NULL AND NOT is_closed AND phone_cipher IS NOT NULL
                """).params(tenant, match.source()).query(byte[].class).optional();
        if (cipher.isEmpty()) return null;
        try {
            String phone = data.open("migration_source", match.source(), "phone_cipher", cipher.get());
            return data.digest("phone", version, phone);
        } catch (BusinessException unavailable) {
            // 순서를 확인하지 못한 건은 만료만 판정하고 다음 재확인까지 일시 보류를 유지한다.
            return null;
        }
    }

    private Optional<Outcome> stored(String tenant, Command c, Member x, Checked checked) {
        return jdbc.sql("""
            SELECT request_id,source_id,check_id,migration_id,status,account_id,first_login_completed_at,hold_reason,previous_request_id,first_result,original_request_id,CASE WHEN close_reason='RETENTION_EXPIRED' THEN NULL ELSE close_type END,
                EXISTS(SELECT FROM account a WHERE a.account_id=q.account_id AND a.status='FIRST_LOGIN')
                OR (q.first_login_event_id IS NULL AND (
                  EXISTS(SELECT FROM first_login_application app WHERE app.account_id=q.account_id AND app.status='COMPLETED')
                  -- 신청 근거가 일시적으로 없어도 가입 전부터 있던 미완료 등록의 대기를 풀지 않는다.
                  OR (q.first_result IN ('CREATED','LINKED') AND EXISTS(
                    SELECT FROM account a WHERE a.account_id=q.account_id AND q.created_at<a.joined_at)))
                  AND EXISTS(
                  SELECT FROM migration_source s WHERE s.tenant_id=q.tenant_id AND s.source_id=q.source_id AND s.retention_years IS NULL)),
                (SELECT w.request_id FROM migration_request w WHERE w.tenant_id=q.tenant_id AND w.source_id=q.source_id
                    AND w.request_id=q.previous_request_id AND w.first_result='WAITING'),
                EXISTS(SELECT FROM migration_request z WHERE z.tenant_id=q.tenant_id AND z.source_id=q.source_id
                    AND z.original_request_id=q.request_id AND z.previous_request_id IS NOT NULL)
            FROM migration_request q
            WHERE tenant_id=? AND (request_id=? OR (source_id=? AND (original_request_id IS NULL OR previous_request_id IS NOT NULL)
                -- 새 판의 직전 보류는 원천 잠금 뒤 소유자와 증빙을 다시 대조한다.
                AND NOT (request_id IS NOT DISTINCT FROM ? AND migration_id=? AND check_id<>?
                    AND status IN ('HELD','REGISTERED') AND hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH'))
                AND NOT EXISTS (SELECT FROM migration_request next
                    WHERE next.tenant_id=q.tenant_id AND next.source_id=q.source_id AND next.previous_request_id=q.request_id)))
            ORDER BY (request_id=?) DESC,created_at DESC LIMIT 1
            """)
                .params(tenant, x.accountRequestId(), checked.source())
                .param(x.previousRequestId())
                .params(c.migrationRef(), checked.checkId(), x.accountRequestId())
                .query((r, n) -> {
                    if (!checked.source().equals(r.getString(2))
                            || !c.migrationRef().equals(r.getString(4))) return Outcome.held("REQUEST_CHANGED");
                    if ("CLOSED".equals(r.getString(5)))
                        return r.getString(12) == null ? Outcome.closed() : Outcome.excluded();
                    if (!checked.checkId().equals(r.getString(3))
                            || !Objects.equals(x.previousRequestId(), r.getString(9)))
                        return Outcome.held("REQUEST_CHANGED");
                    String first = x.accountRequestId().equals(r.getString(1)) ? null : r.getString(1);
                    if ("HELD".equals(r.getString(5)) && r.getString(8) == null) {
                        if ("WAITING".equals(r.getString(10)))
                            return corrections.linked(tenant, checked.source(), r.getString(1));
                        return Outcome.held("REQUEST_CHANGED");
                    }
                    if (r.getString(11) != null) first = r.getString(11);
                    else if (r.getString(14) != null) first = r.getString(14);
                    else if (r.getBoolean(15)) first = r.getString(1);
                    if (r.getString(8) != null) {
                        boolean accepted = "WAITING".equals(r.getString(10)) || "REGISTERED".equals(r.getString(5));
                        return new Outcome(
                                "HELD",
                                null,
                                null,
                                null,
                                r.getString(8),
                                accepted ? Objects.toString(r.getString(11), r.getString(1)) : null);
                    }
                    return switch (r.getString(5)) {
                        case "REGISTERED" ->
                            new Outcome(
                                    "CREATED".equals(r.getString(10)) ? "CREATED" : "LINKED",
                                    r.getString(6),
                                    r.getBoolean(13),
                                    r.getTimestamp(7) == null
                                            ? null
                                            : r.getTimestamp(7).toInstant(),
                                    null,
                                    first);
                        case "WAITING" -> new Outcome("WAITING", null, true, null, null, first);
                        default -> Outcome.held("OWNER_CONFLICT");
                    };
                })
                .optional();
    }

    // 같은 원천의 다른 요청 번호와 일시 보류도 종료에 쓴다. 접수·연결 여부는 migration_request로만 정한다.
    private Outcome register(String tenant, Command command, Input input) {
        var m = input.member();
        var match = input.checked();
        if (input.rejected() != null
                && "DATA_REF_MISMATCH".equals(input.rejected().reason()))
            return check.intakeEnabled() ? corrections.referenceError(tenant, command, m, match) : input.rejected();
        if (input.rejected() != null
                && (m.previousRequestId() != null
                        || "REQUEST_CHANGED".equals(input.rejected().reason())
                        || "CLOSED".equals(input.rejected().result()))) return input.rejected();
        jdbc.sql("SAVEPOINT registration_receipt").update();
        var outcome = apply(tenant, command, input);
        if ("MIGRATION_CLOSED".equals(outcome.reason()) && excluded(tenant, match.source())) {
            outcome = Outcome.excluded();
        } else if (!"CLOSED".equals(outcome.result())
                && !"REQUEST_CHANGED".equals(outcome.reason())
                && !(input.prior() != null
                        && ("OWNER_CONFLICT".equals(outcome.reason())
                                || "WITHDRAWING".equals(outcome.reason())
                                || "SOURCE_UNAVAILABLE".equals(outcome.reason())))) {
            // 일시 보류 또는 중복 응답 직전에 철회가 확정되었으면 닫힌 원천을 다시 기록하지 않는다.
            var closed = jdbc.sql("""
                    SELECT is_closed FROM migration_source WHERE tenant_id=? AND source_id=? FOR UPDATE
                    """)
                    .params(tenant, match.source())
                    .query(Boolean.class)
                    .single();
            if (closed) {
                outcome = excluded(tenant, match.source()) ? Outcome.excluded() : Outcome.closed();
            } else if (!remember(tenant, command, m, match, outcome)) {
                jdbc.sql("ROLLBACK TO SAVEPOINT registration_receipt").update();
                outcome = Outcome.held("REQUEST_CHANGED");
            }
        }
        jdbc.sql("RELEASE SAVEPOINT registration_receipt").update();
        return outcome;
    }

    private boolean excluded(String tenant, String source) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM migration_receipt WHERE tenant_id=? AND source_id=? AND close_type IS NOT NULL AND close_reason IS DISTINCT FROM 'RETENTION_EXPIRED'
                UNION ALL SELECT FROM migration_request WHERE tenant_id=? AND source_id=? AND close_type IS NOT NULL AND close_reason IS DISTINCT FROM 'RETENTION_EXPIRED')
                """)
                .params(tenant, source, tenant, source)
                .query(Boolean.class)
                .single();
    }

    private boolean remember(String tenant, Command command, Member m, Checked match, Outcome outcome) {
        return jdbc.sql("""
                INSERT INTO migration_receipt AS receipt (tenant_id,request_id,migration_id,source_id,check_id,member_ref_hash,first_result,first_reason)
                SELECT ?,?,?,?,?,?,?,? WHERE NOT EXISTS (
                    SELECT FROM migration_request WHERE request_id=? AND (tenant_id,migration_id,source_id,check_id)
                      IS DISTINCT FROM (?,?,?,?))
                ON CONFLICT (request_id) DO UPDATE SET request_id=excluded.request_id
                WHERE receipt.rejected_ref_hash IS NULL AND (receipt.tenant_id,receipt.migration_id,receipt.source_id,receipt.check_id,receipt.member_ref_hash)
                    =(excluded.tenant_id,excluded.migration_id,excluded.source_id,excluded.check_id,excluded.member_ref_hash)
                """)
                        .params(tenant, m.accountRequestId(), command.migrationRef(), match.source(), match.checkId())
                        .param(match.refHash())
                        .param(outcome.result())
                        .param(outcome.reason())
                        .params(m.accountRequestId(), tenant, command.migrationRef(), match.source(), match.checkId())
                        .update()
                == 1;
    }

    private Outcome apply(String tenant, Command command, Input input) {
        if (input.rejected() != null) return input.rejected();
        var x = input.member();
        var match = input.checked();
        if (input.file() == null) {
            // 묶음 키를 확보한 뒤에만 만료와 일시 보류를 재판정한다. 같은 키의 확정 응답은 그대로 재생한다.
            links.recheck(tenant, command.migrationRef(), x, match, input.lockKey() != null);
            return stored(tenant, command, x, match).orElseGet(Outcome::closed);
        }
        var member = input.file().member();
        String phone = AccountInputs.phone(member.phone()),
                name = optional(member.name()),
                birth = optional(member.birthDate());
        var key = phones.lock(phone);
        var eligible = jdbc.sql("""
            SELECT CASE WHEN s.is_closed OR f.ended_at IS NOT NULL OR (s.retention_years IS NOT NULL AND f.service_opened_at IS NULL AND g.retention_until<=clock_timestamp())
                OR migration_deadline(f.service_opened_at,s.retention_years)<=clock_timestamp() THEN 'CLOSED'
                   WHEN NOT f.is_ready_confirmed OR (g.retention_until IS NULL AND f.service_opened_at IS NOT NULL)
                        THEN 'SOURCE_UNAVAILABLE'
                   WHEN s.account_id IS NOT NULL THEN 'OWNER_CONFLICT'
                   WHEN s.retention_years IS NULL THEN 'NO_PERIOD' ELSE 'OPEN' END
            FROM migration_source s JOIN migration_scope b USING(tenant_id)
            JOIN migration_agency g USING(tenant_id,legacy_org_id) JOIN tenant_followup f USING(tenant_id)
            WHERE s.tenant_id=? AND s.source_id=? AND b.migration_id=? FOR UPDATE OF s FOR SHARE OF f,g
            """)
                .params(tenant, match.source(), command.migrationRef())
                .query(String.class)
                .single();
        var existing = stored(tenant, command, x, match);
        if (existing.isPresent()) return existing.get();
        if ("CLOSED".equals(eligible)) return Outcome.closed();
        var prior = input.prior();
        if (corrections.missingReference(tenant, x, match)
                || !Objects.equals(
                        prior, corrections.prior(tenant, command, x, match).orElse(null)))
            return Outcome.held("REQUEST_CHANGED");
        boolean release = prior != null && prior.kind() == MigrationCorrections.Kind.REGISTERED;
        boolean waiting = prior != null && prior.kind() == MigrationCorrections.Kind.WAITING;
        if (!"OPEN".equals(eligible)
                && !"NO_PERIOD".equals(eligible)
                && !(release && "OWNER_CONFLICT".equals(eligible))) return Outcome.held(eligible);
        if (!keys.align(tenant, match.checkId(), match.source(), phone, name, birth))
            return Outcome.held("SOURCE_UNAVAILABLE");
        var owner = jdbc.sql("""
            SELECT p.account_id,a.status,migration_identity_result(p,m)
            FROM citizen_profile p JOIN account a USING(account_id)
            JOIN migration_match m ON m.tenant_id=? AND m.check_id=? AND m.source_id=?
            WHERE p.phone_key=? AND a.role_code='CITIZEN' FOR UPDATE OF p,a
            """)
                .params(tenant, match.checkId(), match.source(), key.key())
                .query((r, n) -> new Owner(r.getString(1), r.getString(2), r.getString(3)))
                .optional();
        String reason = null, user = null;
        if (name == null && birth == null) reason = "PASS_REQUIRED";
        else if (owner.isPresent()) {
            var o = owner.get();
            if ("WITHDRAWING".equals(o.status())) return Outcome.held("WITHDRAWING");
            if ("ACTIVE".equals(o.status())) {
                if ("MATCH".equals(o.decision())) {
                    if ("OPEN".equals(eligible) || release) user = o.id();
                } else reason = MigrationLinks.reason(o.decision());
            } else if (!"JOINING".equals(o.status())) reason = "IDENTITY_INCOMPLETE";
        }
        if (release) {
            if (user == null || prior == null) return Outcome.held("OWNER_CONFLICT");
            return corrections.release(tenant, command, x, match, prior, user);
        }
        if (waiting
                && (user == null
                        || prior == null
                        || input.proof() == null
                        || !corrections.verified(tenant, prior, user, input.proof())))
            return Outcome.held("REQUEST_CHANGED");
        var now = clock.instant();
        String source = match.source();
        // BEFORE INSERT 트리거가 원천 소유자도 갱신하므로 번호 충돌 시 이 회원의 변경을 함께 취소한다.
        jdbc.sql("SAVEPOINT migration_member").update();
        // 원 요청과 최초 사유는 보존한다. 새 요청 저장이 실패하면 기존 보류도 함께 복원한다.
        if (prior != null && !corrections.prepare(tenant, prior, match)) {
            jdbc.sql("RELEASE SAVEPOINT migration_member").update();
            return Outcome.held("REQUEST_CHANGED");
        }
        jdbc.sql("""
            UPDATE migration_source SET phone_cipher=?,name_cipher=?,birth_date_cipher=?
            WHERE tenant_id=? AND source_id=? AND account_id IS NULL AND NOT is_closed
            """)
                .param(data.seal("migration_source", source, "phone_cipher", phone))
                .param(name == null ? null : data.seal("migration_source", source, "name_cipher", name))
                .param(birth == null ? null : data.seal("migration_source", source, "birth_date_cipher", birth))
                .param(tenant)
                .param(source)
                .update();
        String result = reason != null ? "HELD" : user == null || waiting ? "WAITING" : "LINKED";
        int inserted = jdbc.sql("""
            INSERT INTO migration_request(tenant_id,request_id,migration_id,check_id,source_id,input_hash,
                first_result,first_reason,status,account_id,final_result,hold_reason,held_at,previous_request_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (request_id) DO NOTHING
            """)
                .param(tenant)
                .param(x.accountRequestId())
                .param(command.migrationRef())
                .param(match.checkId())
                .param(source)
                .param(match.hash())
                .param(result)
                .param(reason)
                .param(user == null || waiting ? result : "REGISTERED")
                .param(waiting ? null : user)
                .param(user == null || waiting ? null : "LINKED")
                .param(reason)
                .param(reason == null ? null : Timestamp.from(now))
                .param(x.previousRequestId())
                .update();
        if (inserted == 0) jdbc.sql("ROLLBACK TO SAVEPOINT migration_member").update();
        jdbc.sql("RELEASE SAVEPOINT migration_member").update();
        if (inserted == 0) return Outcome.held("REQUEST_CHANGED");
        if (waiting) {
            corrections.complete(
                    tenant, x.accountRequestId(), Objects.requireNonNull(user), Objects.requireNonNull(input.proof()));
            return stored(tenant, command, x, match).orElseThrow();
        }
        if (user != null) links.notifyOwner(user, x.accountRequestId(), now);
        return reason != null ? Outcome.held(reason) : new Outcome(result, user, user == null, null, null, null);
    }
}
