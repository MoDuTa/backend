package com.moduta.account.application.signup;

import static com.moduta.account.application.signup.PrecheckMigration.*;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.migration.MigrationFiles;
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
    private final ConfirmMigrationPass support;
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
            @Nullable String firstRequestId) {
        static Outcome held(String reason) {
            return new Outcome("HELD", null, null, null, reason, null);
        }

        static Outcome closed() {
            return new Outcome("CLOSED", null, null, null, "MIGRATION_CLOSED", null);
        }
    }

    public record Result(List<Outcome> outcomes) {}

    record Checked(String checkId, String source, String hash, String refHash, String verdict, boolean closed) {}

    record Input(
            Member member,
            Checked checked,
            MigrationFiles.@Nullable MemberFile file,
            @Nullable Outcome rejected) {}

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
        var ids = new HashSet<String>();
        for (var member : c.members()) {
            require(member != null
                    && valid(member.accountRequestId())
                    && ids.add(member.accountRequestId())
                    && valid(member.sourceSystemId())
                    && valid(member.legacyMemberId())
                    && member.memberDataRef() != null);
            inputs.add(load(tenant, c, member));
        }
        // 원문 읽기는 트랜잭션 밖에서 끝내고, 묶음 응답에는 기존 회원번호를 저장하지 않는다.
        var response = idem.execute("API-ACC-62", key, c, () -> {
            var byId = new HashMap<String, Outcome>();
            inputs.stream()
                    .sorted(Comparator.comparing(i -> i.file() == null
                            ? ""
                            : AccountInputs.phone(i.file().member().phone())))
                    .forEach(i -> byId.put(i.member().accountRequestId(), register(tenant, c, i)));
            var result = new Result(inputs.stream()
                    .map(i -> byId.get(i.member().accountRequestId()))
                    .toList());
            return result.outcomes().stream().anyMatch(o -> "HELD".equals(o.result()))
                    ? IdempotentResponse.temporary(200, result)
                    : IdempotentResponse.confirmed(200, result);
        });
        return json.convertValue(response.body(), Result.class);
    }

    private Input load(String tenant, Command c, Member x) {
        var found = jdbc.sql("""
            SELECT m.check_id,m.source_id,m.input_hash,m.member_ref_hash,m.result,s.is_closed
            FROM migration_scope b JOIN migration_check c USING(tenant_id,legacy_org_id)
            JOIN migration_match m USING(tenant_id,check_id) JOIN migration_source s USING(tenant_id,source_id)
            WHERE b.tenant_id=? AND b.migration_id=? AND b.legacy_org_id=? AND c.status='DONE'
            AND c.snapshot_version=? AND c.service_name=? AND c.closure_ref=?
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
                        r.getBoolean(6)))
                .optional()
                .orElseThrow(ACC_MIGRATION_SCOPE_MISMATCH::failure);
        if (!AccountInputs.digest(x.memberDataRef()).equals(found.refHash()))
            return new Input(x, found, null, Outcome.held("DATA_REF_MISMATCH"));
        if (!"CLEAR".equals(found.verdict()))
            return new Input(
                    x,
                    found,
                    null,
                    switch (found.verdict()) {
                        case "DUPLICATE" -> Outcome.held("PHONE_DUPLICATE");
                        case "INVALID" -> new Outcome("REJECTED", null, null, null, "PHONE_INVALID", null);
                        case "BIRTH_DATE_INVALID" -> Outcome.held("BIRTH_DATE_INVALID");
                        default -> Outcome.held("OWNER_CONFLICT");
                    });
        var existing = stored(tenant, c, x, found);
        if (existing.isPresent() && "PASS_REQUIRED".equals(existing.get().reason()) && !found.closed())
            support.execute(tenant, x.accountRequestId());
        if (found.closed() || existing.isPresent()) return new Input(x, found, null, null);
        try {
            var file = files.member(tenant, x.memberDataRef());
            if (!check.input(tenant, x.memberDataRef(), file.checksum()).equals(found.hash()))
                return new Input(x, found, null, Outcome.held("CHECK_MISMATCH"));
            return new Input(x, found, file, null);
        } catch (BusinessException ex) {
            return new Input(x, found, null, Outcome.held("SOURCE_UNAVAILABLE"));
        }
    }

    private Optional<Outcome> stored(String tenant, Command c, Member x, Checked checked) {
        return jdbc.sql("""
            SELECT request_id,source_id,check_id,migration_id,status,account_id,first_login_completed_at,hold_reason,previous_request_id
            FROM migration_request WHERE tenant_id=? AND (request_id=? OR (source_id=? AND original_request_id IS NULL))
            ORDER BY (request_id=?) DESC,created_at DESC LIMIT 1
            """)
                .params(tenant, x.accountRequestId(), checked.source(), x.accountRequestId())
                .query((r, n) -> {
                    if (!checked.source().equals(r.getString(2))
                            || !c.migrationRef().equals(r.getString(4))) return Outcome.held("REQUEST_CHANGED");
                    if ("CLOSED".equals(r.getString(5))) return Outcome.closed();
                    if (!checked.checkId().equals(r.getString(3))
                            || !Objects.equals(x.previousRequestId(), r.getString(9)))
                        return Outcome.held("REQUEST_CHANGED");
                    String first = x.accountRequestId().equals(r.getString(1)) ? null : r.getString(1);
                    if (r.getString(8) != null) return Outcome.held(r.getString(8));
                    return switch (r.getString(5)) {
                        case "REGISTERED" ->
                            new Outcome(
                                    "LINKED",
                                    r.getString(6),
                                    false,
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

    private Outcome register(String tenant, Command command, Input input) {
        if (input.rejected() != null) return input.rejected();
        var x = input.member();
        var match = input.checked();
        if (input.file() == null) return stored(tenant, command, x, match).orElseGet(Outcome::closed);
        var member = input.file().member();
        String phone = AccountInputs.phone(member.phone()),
                name = optional(member.name()),
                birth = optional(member.birthDate());
        var key = phones.lock(phone);
        var owner = jdbc.sql("""
            SELECT p.account_id,a.status,migration_identity_result(p,m)
            FROM citizen_profile p JOIN account a USING(account_id)
            JOIN migration_match m ON m.tenant_id=? AND m.check_id=? AND m.source_id=?
            WHERE p.phone_key=? AND a.role_code='CITIZEN' FOR UPDATE OF p,a
            """)
                .params(tenant, match.checkId(), match.source(), key.key())
                .query((r, n) -> new Owner(r.getString(1), r.getString(2), r.getString(3)))
                .optional();
        var eligible = jdbc.sql("""
            SELECT NOT s.is_closed AND s.account_id IS NULL AND f.is_ready_confirmed AND f.ended_at IS NULL
                AND (g.retention_until>clock_timestamp() OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
            FROM migration_source s JOIN migration_scope b USING(tenant_id)
            JOIN migration_agency g USING(tenant_id,legacy_org_id) JOIN tenant_followup f USING(tenant_id)
            WHERE s.tenant_id=? AND s.source_id=? AND b.migration_id=? FOR UPDATE OF s FOR SHARE OF f,g
            """)
                .params(tenant, match.source(), command.migrationRef())
                .query(Boolean.class)
                .single();
        var existing = stored(tenant, command, x, match);
        if (existing.isPresent()) return existing.get();
        if (!eligible) return Outcome.closed();
        if (x.previousRequestId() != null) return Outcome.held("REQUEST_CHANGED");
        String reason = null, user = null;
        if (name == null && birth == null) reason = "PASS_REQUIRED";
        else if (owner.isPresent()) {
            var o = owner.get();
            if ("WITHDRAWING".equals(o.status())) return Outcome.held("WITHDRAWING");
            if ("ACTIVE".equals(o.status())) {
                if ("MATCH".equals(o.decision())) user = o.id();
                else reason = MigrationLinks.reason(o.decision());
            } else if (!"JOINING".equals(o.status())) reason = "IDENTITY_INCOMPLETE";
        }
        var now = clock.instant();
        String source = match.source();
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
        String result = reason != null ? "HELD" : user == null ? "WAITING" : "LINKED";
        jdbc.sql("""
            INSERT INTO migration_request(tenant_id,request_id,migration_id,check_id,source_id,input_hash,
                first_result,first_reason,status,account_id,final_result,hold_reason,held_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
            """)
                .param(tenant)
                .param(x.accountRequestId())
                .param(command.migrationRef())
                .param(match.checkId())
                .param(source)
                .param(match.hash())
                .param(result)
                .param(reason)
                .param(user == null ? result : "REGISTERED")
                .param(user)
                .param(user == null ? null : "LINKED")
                .param(reason)
                .param(reason == null ? null : Timestamp.from(now))
                .update();
        if (user != null) links.notifyOwner(user, x.accountRequestId(), now);
        return reason != null ? Outcome.held(reason) : new Outcome(result, user, user == null, null, null, null);
    }
}
