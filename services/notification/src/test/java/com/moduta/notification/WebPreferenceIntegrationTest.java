package com.moduta.notification;

import static com.moduta.common.core.http.ModutaHeaders.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.json.JsonCompareMode.STRICT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.notification.application.preference.ManageWebPreference;
import com.moduta.notification.application.preference.dto.WebPreferenceCommand;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;

/** F-NTF-01 알림 수신 설정 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class WebPreferenceIntegrationTest {
    private static final String PATH = "/me/notification/web-preference";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ManageWebPreference preferences;

    private TrustedRequests admin() {
        return fromGateway().user(TENANT_MASTER, "admin").header(USER_TENANT_ID, "001");
    }

    private ResultActions save(TrustedRequests who, boolean enabled) throws Exception {
        return mvc.perform(
                put(PATH).with(who).contentType("application/json").content("{\"isPopupEnabled\":" + enabled + "}"));
    }

    private void expectPreference(ResultActions response, boolean enabled, boolean isDefault) throws Exception {
        response.andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"isPopupEnabled":%s,"isDefault":%s}}
                """.formatted(enabled, isDefault), STRICT));
    }

    @ParameterizedTest
    @EnumSource(
            value = UserRole.class,
            names = {"TENANT_MASTER", "TENANT_GENERAL", "CENTRAL_MASTER", "CENTRAL_GENERAL", "BILLING_OPERATOR"})
    @DisplayName("API-NTF-04·05 F-NTF-01 A2 최초 조회는 저장하지 않고 켜짐을 직접 저장하면 기본값 표시를 없앤다")
    void distinguishesExplicitTrueFromDefault(UserRole role) throws Exception {
        var who = fromGateway().user(role, "me");
        if (role == BILLING_OPERATOR) who.header(ACCOUNT_STATUS_VERSION, "7");
        if (role == TENANT_MASTER || role == TENANT_GENERAL) who.header(USER_TENANT_ID, "001");
        expectPreference(mvc.perform(get(PATH).with(who)), true, true);
        assertThat(jdbc.sql("SELECT count(*) FROM web_preference")
                        .query(Integer.class)
                        .single())
                .isZero();
        expectPreference(save(who, true), true, false);
        expectPreference(save(who, true), true, false);
        expectPreference(mvc.perform(get(PATH).with(who)), true, false);
        expectPreference(save(who, false), false, false);
        expectPreference(mvc.perform(get(PATH).with(who)), false, false);
    }

    @Test
    @DisplayName("API-NTF-04·05 R-NTF-01 청구 담당자 상태 버전이 없으면 조회·변경 모두 거절하고 설정을 보존한다")
    void requiresBillingVersion() throws Exception {
        var who = fromGateway().user(BILLING_OPERATOR, "operator").header(SESSION_VERSION, "7");
        jdbc.sql("INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('operator',true)")
                .update();
        mvc.perform(get(PATH).with(who))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NTF_ACCOUNT_STATUS_VERSION_REQUIRED"));
        save(who, false)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NTF_ACCOUNT_STATUS_VERSION_REQUIRED"));
        assertThat(jdbc.sql("SELECT is_popup_enabled FROM web_preference WHERE account_id='operator'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("API-NTF-05 F-NTF-03 E3 모든 접속의 대기·재시도만 끝내고 다시 켜도 이전 팝업을 복원하지 않는다")
    void cancelsOnlyOwnPendingPopups() throws Exception {
        expectPreference(save(admin(), true), true, false);
        seedPopups();
        jdbc.sql("""
                INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
                VALUES ('item','001','req','title','body',now())
                """).update();
        jdbc.sql(
                        "INSERT INTO read_receipt(notification_id,account_id,tenant_id,read_at) VALUES ('item','admin','001',now())")
                .update();
        jdbc.sql(
                        "INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES ('admin','device','ON','GRANTED',1)")
                .update();

        expectPreference(save(admin(), false), false, false);
        assertCancellations();
        expectPreference(save(admin(), false), false, false);
        expectPreference(
                mvc.perform(get(PATH)
                        .with(fromGateway().user(TENANT_MASTER, "other").header(USER_TENANT_ID, "001"))),
                true,
                true);
        expectPreference(save(admin(), true), true, false);
        assertCancellations();
        assertThatThrownBy(() -> jdbc.sql("UPDATE delivery SET status='PENDING' WHERE delivery_id='first'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("no popup resurrection");
        assertThat(jdbc.sql("""
                SELECT i.title FROM inbox_item i JOIN read_receipt r USING(notification_id)
                WHERE i.notification_id='item' AND r.account_id='admin' AND i.marked_at IS NULL
                """).query(String.class).single()).isEqualTo("title");
        assertThat(jdbc.sql("SELECT choice FROM app_preference WHERE account_id='admin' AND device_id='device'")
                        .query(String.class)
                        .single())
                .isEqualTo("ON");
    }

    @Test
    @DisplayName("API-NTF-05 D-NTF-06 두 접속에서 동시에 처음 끄면 설정 한 건과 종료 결과만 남는다")
    void concurrentDisable() throws Exception {
        seedPopups();
        var start = new CyclicBarrier(2);
        Callable<ResultActions> disable = () -> {
            start.await(10, TimeUnit.SECONDS);
            return save(admin().header(SESSION_ID, Thread.currentThread().getName()), false);
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(disable);
            var second = pool.submit(disable);
            expectPreference(first.get(30, TimeUnit.SECONDS), false, false);
            expectPreference(second.get(30, TimeUnit.SECONDS), false, false);
        }
        assertThat(jdbc.sql("SELECT is_popup_enabled FROM web_preference WHERE account_id='admin'")
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertCancellations();
    }

    @Test
    @DisplayName("API-NTF-05 D-NTF-06 끄기를 롤백하면 설정과 대기·재시도 시각이 함께 복원된다")
    void rollsBackCancellationWithPreference() throws Exception {
        seedPopups();
        transactions.executeWithoutResult(tx -> {
            preferences.execute(WebPreferenceCommand.builder()
                    .accountId("admin")
                    .role(TENANT_MASTER)
                    .popupEnabled(false)
                    .build());
            assertCancellations();
            tx.setRollbackOnly();
        });
        expectPreference(mvc.perform(get(PATH).with(admin())), true, true);
        assertThat(jdbc.sql("""
                SELECT status FROM delivery WHERE recipient_id='admin' AND next_attempt_at IS NOT NULL
                """).query(String.class).list()).containsExactlyInAnyOrder("PENDING", "TEMP_FAILED");
    }

    private void seedPopups() {
        jdbc.sql("""
                INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                                         occurred_at,requested_at,priority,payload)
                VALUES ('req','REPORT','URGENT_REPORT','report','001','WEB_ROLE','TENANT_MASTER',now(),now(),'URGENT','{}')
                """).update();
        jdbc.sql("""
                INSERT INTO web_connection(connection_id,account_id,session_id,role_code,tenant_id,last_seen_at,expires_at)
                SELECT id,owner,id,'TENANT_MASTER','001',now(),now()+interval '1 hour'
                FROM (VALUES ('first','admin'),('retry','admin'),('done','admin'),('another','other')) AS c(id,owner)
                """).update();
        jdbc.sql("""
                INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
                                     status,next_attempt_at,connection_id)
                SELECT connection_id,'req','001','POPUP',connection_id,account_id,session_id,
                       CASE connection_id WHEN 'retry' THEN 'TEMP_FAILED' WHEN 'done' THEN 'ACCEPTED' ELSE 'PENDING' END,
                       CASE WHEN connection_id <> 'done' THEN now()+interval '1 minute' END,connection_id
                FROM web_connection
                """).update();
    }

    private void assertCancellations() {
        assertThat(jdbc.sql("""
                SELECT delivery_id, status, next_attempt_at IS NULL AS ended FROM delivery
                """)
                        .query((rs, row) -> tuple(rs.getString(1), rs.getString(2), rs.getBoolean(3)))
                        .list())
                .containsExactlyInAnyOrder(
                        tuple("first", "SKIPPED", true),
                        tuple("retry", "SKIPPED", true),
                        tuple("done", "ACCEPTED", true),
                        tuple("another", "PENDING", false));
    }
}
