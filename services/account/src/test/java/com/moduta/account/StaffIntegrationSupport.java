package com.moduta.account;

import static org.mockito.Mockito.*;

import com.moduta.account.application.staff.*;
import com.moduta.account.infra.client.TenantStatusClient;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.common.web.testing.TrustedRequests;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** F-ACC-11~16 관리자·배송기사 계정 관리의 유효한 세션과 관할. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(RedisTestConfiguration.class)
abstract class StaffIntegrationSupport {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    StaffContacts contacts;

    @MockitoBean
    TenantStatusClient tenant;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        CitizenSignupIntegrationTest.keys(registry);
    }

    @BeforeEach
    void allowTenant() {
        tenantStatus("READY", true);
    }

    void tenantStatus(String status, Boolean allowed) {
        doAnswer(inv -> ApiResponse.of(new TenantStatusClient.Status(
                        inv.getArgument(0), status, new TenantStatusClient.Flags(allowed))))
                .when(tenant)
                .status(anyString());
    }

    String id() {
        return numbers.next();
    }

    int events(String type) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type=?")
                .param(type)
                .query(Integer.class)
                .single();
    }

    TrustedRequests as(StaffActor actor) {
        var req = TrustedRequests.fromGateway()
                .user(UserRole.valueOf(actor.role()), actor.id())
                .header("X-Session-ID", actor.sessionId())
                .header("X-Session-Version", Long.toString(actor.sessionVersion()));
        if (actor.tenantId() != null) req.userTenant(new TenantId(actor.tenantId()));
        return req;
    }

    StaffActor staff(String role, String tenantId, String name) {
        var actor = new StaffActor(id(), role, tenantId, id(), 1);
        if (tenantId != null)
            jdbc.sql(
                            "INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed) VALUES (?,1,1,true) ON CONFLICT DO NOTHING")
                    .param(tenantId)
                    .update();
        int seq = jdbc.sql("SELECT count(*)+1 FROM account WHERE role_code=? AND tenant_id IS NOT DISTINCT FROM ?")
                .param(role)
                .param(tenantId)
                .query(Integer.class)
                .single();
        String suffix = "%04d".formatted(seq);
        String login = switch (role) {
            case "TENANT_MASTER" -> "tnt_" + tenantId + "_master";
            case "TENANT_GENERAL" -> "tnt_" + tenantId + "_gen_" + suffix;
            case "DRIVER" -> "drv_" + tenantId + "_" + suffix;
            case "ROOT" -> "root";
            case "CENTRAL_MASTER" -> "central_master";
            case "CENTRAL_GENERAL" -> "central_gen_" + suffix;
            case "ACCOUNT_OPERATOR" -> "account_op_" + suffix;
            case "BILLING_OPERATOR" -> "billing_op_" + suffix;
            default -> throw new IllegalArgumentException(role);
        };
        jdbc.sql(
                        "INSERT INTO account(account_id,role_code,tenant_id,login_id,status,session_version,record_no) VALUES (?,?,?,?,'ACTIVE',1,1)")
                .params(actor.id(), role)
                .param(tenantId)
                .param(login)
                .update();
        contacts.add(actor.id(), role, tenantId, name, "DRIVER".equals(role) ? "01012345678" : null);
        jdbc.sql("""
            INSERT INTO login_session(account_id,tenant_id,session_id,session_version,record_no,login_state_version,login_at,absolute_expires_at,is_auto_login)
            VALUES (?,?,?,1,1,?,now(),now()+interval '1 hour',false)
            """)
                .param(actor.id())
                .param(tenantId)
                .param(actor.sessionId())
                .param(role.equals("BILLING_OPERATOR") ? 1L : null)
                .update();
        return actor;
    }
}
