package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.application.staff.dto.IssueStaffResult;
import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-11 관리자 계정 발급, F-ACC-14 배송기사 계정 발급의 공통 흐름 S4. */
@Component
@RequiredArgsConstructor
class StaffIssuance {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime time;
    private final BusinessNumbers numbers;
    private final StaffAccess access;
    private final StaffContacts contacts;
    private final StaffEvents events;
    private final Passwords passwords;
    private final PersonalData data;

    private record Request(
            StaffActor actor,
            String requestId,
            String role,
            String name,
            @Nullable String phone) {
        String function() {
            return "DRIVER".equals(role) ? "F-ACC-14" : "F-ACC-11";
        }

        String scope() {
            return Objects.toString(actor.tenantId(), "000");
        }

        String digest(PersonalData data, long version) {
            return data.digest(
                    "identity",
                    version,
                    function(),
                    actor.id(),
                    scope(),
                    requestId,
                    role,
                    name,
                    Objects.toString(phone, ""));
        }

        boolean matches(PersonalData data, String original) {
            long current = data.version("identity");
            if (original.equals(digest(data, current))) return true;
            // D-ACC-77. 최초 입력을 다시 보관하지 않고 교체 전 키로 기록된 발급도 대조한다.
            return data.identityKeyVersions().stream()
                    .anyMatch(version -> version != current && original.equals(digest(data, version)));
        }

        @Override
        public String toString() {
            return "Issue[redacted]";
        }
    }

    IssueStaffResult issue(
            StaffActor actor,
            String issuer,
            String role,
            @Nullable String requestId,
            String rawName,
            @Nullable String phone) {
        String tenant = actor.tenantId();
        String name = StaffContacts.name(rawName);
        boolean master = "CENTRAL_MASTER".equals(role);
        // 중앙 MASTER는 외부 요청 번호가 없다. 이력에는 플랫폼 단일 계정의 고정 ID를 쓴다.
        String request = master ? "central_master" : StaffContacts.requestId(requestId);
        var input = new Request(actor, request, role, name, phone);

        var prior = Objects.requireNonNull(tx.execute(status -> {
            access.require(actor, issuer);
            return existing(input);
        }));
        if (prior.isPresent()) return prior.get();
        if (tenant != null) access.manage(tenant);

        return Objects.requireNonNull(tx.execute(status -> {
            // 같은 관할의 같은 기능은 발급 번호와 순번을 함께 직렬화한다. 중앙 GENERAL·청구 담당자 간 요청 번호 충돌도 포함한다.
            jdbc.sql("SELECT pg_advisory_xact_lock(2114, hashtext(?))")
                    .param(input.function() + ":" + input.scope())
                    .query()
                    .singleRow();
            if (tenant != null
                    && !jdbc.sql("SELECT ended_at IS NULL FROM tenant_followup WHERE tenant_id=? FOR SHARE")
                            .param(tenant)
                            .query(Boolean.class)
                            .optional()
                            .orElse(false)) {
                throw ACC_TENANT_NOT_MANAGEABLE.failure();
            }
            var issuerExpiry = access.requireSession(actor, issuer);
            return existing(input).orElseGet(() -> create(input, issuerExpiry));
        }));
    }

    private Optional<IssueStaffResult> existing(Request input) {
        String role = input.role();
        if (role.equals("CENTRAL_MASTER")) {
            if (jdbc.sql("SELECT EXISTS(SELECT FROM account WHERE role_code='CENTRAL_MASTER')")
                    .query(Boolean.class)
                    .single()) throw ACC_CENTRAL_MASTER_EXISTS.failure();
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT r.input_hash, r.status, a.account_id, a.login_id, a.role_code, c.contact_id, c.name_cipher
                FROM staff_request r LEFT JOIN account a ON a.account_id=r.target_id
                    AND a.tenant_id IS NOT DISTINCT FROM r.tenant_id
                LEFT JOIN staff_contact c ON c.account_id=a.account_id AND c.ended_at IS NULL
                    AND c.tenant_id IS NOT DISTINCT FROM a.tenant_id
                WHERE r.function_code=? AND r.actor_id=? AND coalesce(r.tenant_id,'000')=?
                    AND r.request_id=?
                """)
                .params(input.function(), input.actor().id(), input.scope(), input.requestId())
                .query((rs, n) -> {
                    if (!input.matches(data, rs.getString("input_hash"))) throw ACC_REQUEST_CONFLICT.failure();
                    if (!"DONE".equals(rs.getString("status"))
                            || !role.equals(rs.getString("role_code"))
                            || rs.getBytes("name_cipher") == null) throw ACC_RESULT_UNCONFIRMED.failure();
                    String id = rs.getString("account_id");
                    return IssueStaffResult.builder()
                            .result("ALREADY_ISSUED")
                            .accountId(id)
                            .loginId(rs.getString("login_id"))
                            .roleCode(role)
                            .name(data.open(
                                    "staff_contact",
                                    rs.getString("contact_id"),
                                    "name_cipher",
                                    rs.getBytes("name_cipher")))
                            .build();
                })
                .optional();
    }

    private IssueStaffResult create(Request input, Instant issuerExpiry) {
        var actor = input.actor();
        var tenant = actor.tenantId();
        String role = input.role();
        String id = numbers.next(), login = loginId(role, tenant);
        String password = "Tq4!" + data.randomToken(15);
        String passwordHash = passwords.hash(password);
        var now = time.now();
        if (!now.isBefore(issuerExpiry)) throw ACC_REQUESTER_INVALID.failure();
        var end = now.plus(Duration.ofDays(7));
        jdbc.sql("""
                INSERT INTO account(account_id,tenant_id,role_code,status,login_id,password_hash,is_change_required,temporary_expires_at)
                VALUES (?,?,?,'ACTIVE',?,?,true,?)
                """)
                .param(id)
                .param(tenant)
                .params(role, login, passwordHash, Timestamp.from(end))
                .update();
        contacts.add(id, role, tenant, input.name(), input.phone());
        jdbc.sql("""
                INSERT INTO staff_request(action,actor_id,tenant_id,request_id,input_hash,target_id,status,result_code,function_code)
                VALUES (?,?,?,?,?,?,'DONE','ISSUED',?)
                """)
                .params(role.equals("DRIVER") ? "ISSUE_DRIVER" : "ISSUE_ADMIN", actor.id())
                .param(tenant)
                .params(input.requestId(), input.digest(data, data.version("identity")), id, input.function())
                .update();
        events.issued(actor, id, role, tenant, now);
        return IssueStaffResult.builder()
                .result("ISSUED")
                .accountId(id)
                .loginId(login)
                .roleCode(role)
                .name(input.name())
                .temporaryPassword(password)
                .temporaryExpiresAt(end)
                .build();
    }

    private String loginId(String role, @Nullable String tenant) {
        if (role.equals("CENTRAL_MASTER")) return "central_master";
        String prefix = switch (role) {
            case "TENANT_GENERAL" -> "tnt_" + tenant + "_gen_";
            case "DRIVER" -> "drv_" + tenant + "_";
            case "CENTRAL_GENERAL" -> "central_gen_";
            case "ACCOUNT_OPERATOR" -> "account_op_";
            case "BILLING_OPERATOR" -> "billing_op_";
            default -> throw ACC_ROLE_NOT_ISSUABLE.failure();
        };
        // 중지 계정까지 포함해 마지막 순번 다음부터 발급한다. 9999 뒤에는 자릿수를 늘린다.
        BigInteger next =
                jdbc.sql("""
                SELECT coalesce(max(substring(login_id FROM '([0-9]+)$')::numeric),0)+1
                FROM account WHERE role_code=? AND tenant_id IS NOT DISTINCT FROM ?
                """).param(role).param(tenant).query(BigInteger.class).single();
        return prefix + String.format(Locale.ROOT, "%04d", next);
    }
}
