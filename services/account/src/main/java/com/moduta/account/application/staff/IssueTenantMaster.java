package com.moduta.account.application.staff;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.domain.PersonalData;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-18 지자체 MASTER 발급. 같은 지자체 발급은 최초 한 번만 비밀번호를 공개한다. */
@Service
@RequiredArgsConstructor
public class IssueTenantMaster {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final PersonalData data;
    private final Passwords passwords;
    private final DatabaseTime time;
    private final LoginAudit audit;

    public record Command(String tenantId, String managerName, String requesterId) {}

    public record Result(
            String result,
            String accountId,
            String loginId,
            @Nullable String temporaryPassword,
            @Nullable Instant temporaryExpiresAt) {
        @Override
        public String toString() {
            return "Master[" + result + "]";
        }
    }

    @Transactional
    public Result execute(Command c) {
        String tenant = c.tenantId();
        if (tenant == null || !tenant.matches("(?!000)[0-9]{3}")) throw ACC_INVALID_REQUEST.failure();
        if (c.requesterId() == null
                || jdbc.sql(
                                "SELECT account_id FROM account WHERE account_id=? AND role_code='CENTRAL_MASTER' AND status='ACTIVE' FOR SHARE")
                        .param(c.requesterId())
                        .query(String.class)
                        .optional()
                        .isEmpty()) throw ACC_REQUESTER_INVALID.failure();
        jdbc.sql(
                        "INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed) VALUES (?,0,0,false) ON CONFLICT DO NOTHING")
                .param(tenant)
                .update();
        if (jdbc.sql("SELECT ended_at IS NOT NULL FROM tenant_followup WHERE tenant_id=? FOR UPDATE")
                .param(tenant)
                .query(Boolean.class)
                .single()) throw ACC_TENANT_ENDED.failure();
        String login = "tnt_" + tenant + "_master";
        var prior = jdbc.sql("SELECT account_id FROM account WHERE tenant_id=? AND role_code='TENANT_MASTER'")
                .param(tenant)
                .query(String.class)
                .optional();
        if (prior.isPresent()) return new Result("ALREADY_EXISTS", prior.get(), login, null, null);
        if (c.managerName() == null || !c.managerName().strip().matches("[^\\p{Cntrl}]{2,30}"))
            throw ACC_MANAGER_NAME_INVALID.failure();
        var now = time.now();
        var end = now.plus(Duration.ofDays(7));
        String password = "Tq4!" + data.randomToken(15), id = numbers.next();
        jdbc.sql(
                        "INSERT INTO account(account_id,tenant_id,role_code,status,login_id,password_hash,is_change_required,temporary_expires_at) VALUES (?,?,'TENANT_MASTER','ACTIVE',?,?,true,?)")
                .params(id, tenant, login, passwords.hash(password), java.sql.Timestamp.from(end))
                .update();
        var pk = jdbc.sql("SELECT nextval(pg_get_serial_sequence('staff_contact','contact_id'))")
                .query(Long.class)
                .single();
        jdbc.sql(
                        "INSERT INTO staff_contact(contact_id,tenant_id,account_id,role_code,name_cipher) OVERRIDING SYSTEM VALUE VALUES (?,?,?,'TENANT_MASTER',?)")
                .params(
                        pk,
                        tenant,
                        id,
                        data.seal(
                                "staff_contact",
                                pk.toString(),
                                "name_cipher",
                                c.managerName().strip()))
                .update();
        var inputHash = data.digest(
                "identity",
                data.version("identity"),
                "ISSUE_MASTER",
                tenant,
                c.requesterId(),
                c.managerName().strip());
        jdbc.sql("""
                INSERT INTO staff_request(action,actor_id,tenant_id,request_id,input_hash,target_id,status,result_code,function_code)
                VALUES ('ISSUE_MASTER',?,?,?,?,?,'DONE','ISSUED','F-ACC-18')
                """).params(c.requesterId(), tenant, tenant, inputHash, id).update();
        audit.changed("ACCOUNT_ISSUED", c.requesterId(), "CENTRAL_MASTER", id, tenant, now);
        return new Result("ISSUED", id, login, password, end);
    }
}
