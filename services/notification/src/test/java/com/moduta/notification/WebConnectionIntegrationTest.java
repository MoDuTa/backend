package com.moduta.notification;

import static com.moduta.common.core.http.ModutaHeaders.*;
import static com.moduta.common.core.testing.TestNumbers.next;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.MeWebConnectionController;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. API-NTF-09·10과 PostgreSQL의 기존 전달 기록을 함께 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class WebConnectionIntegrationTest {
    private static final String PATH = "/me/notification/web-connections";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MeWebConnectionController controller;

    @Autowired
    TransactionTemplate transactions;

    private TrustedRequests admin() {
        return fromGateway()
                .user(TENANT_MASTER, "admin")
                .userTenant(new TenantId("001"))
                .header(SESSION_ID, "s1");
    }

    private TrustedRequests operator() {
        return fromGateway()
                .user(BILLING_OPERATOR, "op")
                .header(SESSION_ID, "s2")
                .header(ACCOUNT_STATUS_VERSION, "7");
    }

    private String register(TrustedRequests user, boolean enabled) throws Exception {
        var body = mvc.perform(post(PATH).with(user))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isPopupEnabled").value(enabled))
                .andExpect(jsonPath("$.data.pollIntervalSeconds").value(5))
                .andExpect(jsonPath("$.data.idleTimeoutSeconds").value(30))
                .andExpect(jsonPath("$.data.sessionId").doesNotExist())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        String id = json.readTree(body).at("/data/connectionId").asString();
        assertThat(UUID.fromString(id).version()).isEqualTo(7);
        return id;
    }

    private ResultActions poll(String id, TrustedRequests user) throws Exception {
        return mvc.perform(get(PATH + "/{id}/popups", id).with(user));
    }

    private void missing(String id, TrustedRequests user) throws Exception {
        poll(id, user)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NTF_CONNECTION_NOT_FOUND"));
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private void pending(String connection, String id, String kind) {
        jdbc.sql("""
INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,assignment_no,
                         business_ref,occurred_at,requested_at,priority,expires_at,payload)
SELECT :id,CASE WHEN role_code='BILLING_OPERATOR' THEN 'BILLING' ELSE 'RENTAL' END,:kind,:id,'001',
       CASE WHEN role_code='BILLING_OPERATOR' THEN 'WEB_OPERATOR' ELSE 'WEB_ROLE' END,
       CASE WHEN role_code='BILLING_OPERATOR' THEN account_id ELSE role_code END,
       CASE WHEN role_code='BILLING_OPERATOR' THEN 3 END,'task',now(),now(),'NORMAL',now()+interval '1 hour','{}'
FROM web_connection WHERE connection_id=:connection
""")
                .param("id", id)
                .param("kind", kind)
                .param("connection", connection)
                .update();
        jdbc.sql("""
INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
VALUES ('n-' || :id,'001',:id,'알림 제목','본문',clock_timestamp())
""").param("id", id).update();
        jdbc.sql("""
INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
                     login_state_version,connection_id,expires_at,status)
SELECT :id,:id,'001','POPUP',connection_id,account_id,session_id,login_state_version,connection_id,
       now()+interval '10 minutes','PENDING' FROM web_connection WHERE connection_id=:connection
""").param("id", id).param("connection", connection).update();
    }

    private void temporarilyFailed(String connection, String kind) {
        pending(connection, "retry", kind);
        jdbc.sql("""
UPDATE delivery SET status='TEMP_FAILED',next_attempt_at=now()+interval '1 minute'
WHERE delivery_id='retry'
""").update();
        jdbc.sql("""
INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result)
VALUES ('retry',1,'001',now(),now(),'TEMP_FAILED')
""").update();
    }

    private String billing() throws Exception {
        jdbc.sql(
                        "INSERT INTO billing_operator(account_id,status,state_version,checked_at) VALUES ('op','ACTIVE',7,now())")
                .update();
        jdbc.sql("""
INSERT INTO billing_assignment(task_id,tenant_id,assignment_no,operator_id,assigned_state_version,assigned_at)
VALUES ('task','001',3,'op',7,now())
""").update();
        var connection = register(operator(), true);
        pending(connection, "bill", "BIL_MANUAL_CHECK");
        return connection;
    }

    @Test
    @DisplayName("API-NTF-09·10 F-NTF-03 기본. 최초 접속만 팝업을 받고 API-NTF-08을 호출하기 전에는 읽음이 없다")
    void originalConnection() throws Exception {
        String id = register(admin(), true);
        var before = jdbc.sql("SELECT last_seen_at FROM web_connection")
                .query(OffsetDateTime.class)
                .single();
        pending(id, "outage", "COMM_OUTAGE");
        String next = register(admin(), true);
        assertThat(next).isNotEqualTo(id);
        poll(next, admin())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.popups").isEmpty());
        poll(id, admin())
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.isPopupEnabled").value(true))
                .andExpect(jsonPath("$.data.popups.length()").value(1))
                .andExpect(jsonPath("$.data.popups[0].notificationId").value("n-outage"))
                .andExpect(jsonPath("$.data.popups[0].kind").value("COMM_OUTAGE"))
                .andExpect(jsonPath("$.data.popups[0].sourceService").value("RENTAL"))
                .andExpect(jsonPath("$.data.popups[0].priority").value("NORMAL"))
                .andExpect(jsonPath("$.data.popups[0].title").value("알림 제목"))
                .andExpect(jsonPath("$.data.popups[0].body").value("본문"))
                .andExpect(jsonPath("$.data.popups[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data.popups[0].receivedAt").isString())
                .andExpect(jsonPath("$.data.popups[0].deliveryId").doesNotExist());
        assertThat(jdbc.sql("""
SELECT last_seen_at FROM web_connection WHERE connection_id=? AND account_id='admin' AND session_id='s1'
AND tenant_id='001' AND role_code='TENANT_MASTER' AND login_state_version IS NULL
AND expires_at-last_seen_at=interval '30 seconds'
""").param(id).query(OffsetDateTime.class).single()).isAfter(before);
        poll(id, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(count("SELECT count(*) FROM delivery WHERE status='ACCEPTED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='ACCEPTED' AND attempt_no=1"))
                .isOne();
        assertThat(count("SELECT count(*) FROM read_receipt")).isZero();
    }

    @Test
    @DisplayName("API-NTF-10 R-NTF-01 없는 접속과 다른 계정·세션·소속·역할의 접속은 404이고 기존 기록을 갱신하지 않는다")
    void scope() throws Exception {
        String id = register(admin(), true);
        pending(id, "outage", "COMM_OUTAGE");
        missing("absent", admin());
        missing(id, admin().header(USER_ID, "other"));
        missing(id, admin().header(SESSION_ID, "other"));
        missing(id, admin().userTenant(new TenantId("002")));
        missing(id, admin().user(TENANT_GENERAL, "admin"));
        assertThat(count("SELECT count(*) FROM web_connection WHERE last_seen_at=created_at"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery WHERE status='PENDING'"))
                .isOne();
    }

    @ParameterizedTest
    @EnumSource(
            value = UserRole.class,
            names = {"TENANT_MASTER", "TENANT_GENERAL"})
    @DisplayName("API-NTF-09 지자체 관리자 소속 누락은 접속 등록에서 400, API-NTF-06~08 알림함에서 403이다")
    void missingTenant(UserRole role) throws Exception {
        var user = fromGateway().user(role, "admin").header(SESSION_ID, "s1");
        mvc.perform(post(PATH).with(user))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        assertThat(count("SELECT count(*) FROM web_connection")).isZero();

        String inbox = "/me/notification/notifications";
        for (var request : List.of(get(inbox), get(inbox + "/unread-count"), post(inbox + "/{id}/reads", next()))) {
            mvc.perform(request.with(user))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("NTF_ROLE_NOT_ALLOWED"));
        }
        assertThat(count("SELECT count(*) FROM read_receipt")).isZero();
    }

    @Test
    @DisplayName("API-NTF-09·10 F-NTF-03 청구 로그인 상태 버전 누락은 세션 버전으로 대체하지 않는다")
    void missingVersion() throws Exception {
        var user = fromGateway()
                .user(BILLING_OPERATOR, "op")
                .header(SESSION_ID, "s2")
                .header(SESSION_VERSION, "7");
        mvc.perform(post(PATH).with(user))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NTF_ACCOUNT_STATUS_VERSION_REQUIRED"));
        assertThat(count("SELECT count(*) FROM web_connection")).isZero();
        String id = billing();
        poll(id, user)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NTF_ACCOUNT_STATUS_VERSION_REQUIRED"));
        missing(id, operator().header(ACCOUNT_STATUS_VERSION, "9"));
        assertThat(count("SELECT count(*) FROM web_connection WHERE last_seen_at=created_at AND login_state_version=7"))
                .isOne();
        poll(id, operator())
                .andExpect(jsonPath("$.data.popups[0].notificationId").value("n-bill"));
    }

    @Test
    @DisplayName("API-NTF-09·10 F-NTF-03 E3 중앙 관리자가 설정을 끈 뒤 다시 켜도 이전 접속의 대기 건은 복원되지 않는다")
    void disabled() throws Exception {
        var central = fromGateway().user(CENTRAL_GENERAL, "admin").header(SESSION_ID, "s3");
        String id = register(central, true);
        pending(id, "outage", "COMM_OUTAGE");
        jdbc.sql("INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('admin',false)")
                .update();
        register(central, false);
        poll(id, central)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPopupEnabled").value(false))
                .andExpect(jsonPath("$.data.popups").isEmpty());
        jdbc.sql("UPDATE web_preference SET is_popup_enabled=true").update();
        poll(id, central).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(count("SELECT count(*) FROM delivery WHERE status='SKIPPED'"))
                .isOne();
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 E3 만료·종료 접속은 갱신하지 않고 남은 전달을 생략한다")
    void ended() throws Exception {
        jdbc.sql("""
INSERT INTO web_connection(connection_id,account_id,role_code,tenant_id,session_id,last_seen_at,expires_at)
VALUES ('expired','admin','TENANT_MASTER','001','s1',now()-interval '30 seconds',now())
""").update();
        missing("expired", admin());
        String id = register(admin(), true);
        pending(id, "outage", "COMM_OUTAGE");
        jdbc.sql("UPDATE web_connection SET closed_at=clock_timestamp() WHERE connection_id=?")
                .param(id)
                .update();
        missing(id, admin());
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='SKIPPED' AND reason='CONNECTION_CLOSED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM web_connection WHERE expires_at<=now()"))
                .isOne();
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 E5 원 요청·전달 기한과 중요 공지를 각각 검사하고 생략 사유를 남긴다")
    void ineligible() throws Exception {
        String id = register(admin(), true);
        pending(id, "expired", "COMM_OUTAGE");
        pending(id, "request", "COMM_OUTAGE");
        pending(id, "notice", "NTF_IMPORTANT_NOTICE");
        pending(id, "normal", "COMM_OUTAGE");
        jdbc.sql("UPDATE delivery SET expires_at=now() WHERE delivery_id='expired'")
                .update();
        jdbc.sql("UPDATE send_request SET expires_at=now() WHERE request_id='request'")
                .update();
        poll(id, admin())
                .andExpect(jsonPath("$.data.popups.length()").value(1))
                .andExpect(jsonPath("$.data.popups[0].notificationId").value("n-normal"));
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE reason='EXPIRED'"))
                .isEqualTo(2);
        assertThat(
                        count(
                                "SELECT count(*) FROM delivery_attempt WHERE delivery_id='notice' AND result='SKIPPED' AND reason='IMPORTANT_NOTICE'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery WHERE status='SKIPPED'"))
                .isEqualTo(3);
        assertThat(count("SELECT count(*) FROM inbox_item")).isEqualTo(4);
    }

    @Test
    @DisplayName("API-NTF-09·10 NF-NTF-07 5분간 조회하지 않은 뒤에는 재등록하고 통신 장애를 알림함에서만 확인한다")
    void idleTab() throws Exception {
        jdbc.sql("""
INSERT INTO web_connection(connection_id,account_id,role_code,tenant_id,session_id,last_seen_at,expires_at,created_at)
VALUES ('idle','admin','TENANT_MASTER','001','s1',now()-interval '5 minutes',
        now()-interval '270 seconds',now()-interval '5 minutes')
""").update();
        jdbc.sql("""
INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                         occurred_at,requested_at,priority,expires_at,payload)
VALUES ('alarm','RENTAL','COMM_OUTAGE','alarm','001','WEB_ROLE','TENANT_MASTER',
        now()-interval '2 minutes',now()-interval '2 minutes','NORMAL',now()+interval '1 hour','{}')
""").update();
        jdbc.sql("""
INSERT INTO inbox_item(notification_id,tenant_id,request_id,title,body,received_at)
VALUES ('n-alarm','001','alarm','지자체 통신 장애','본문',now()-interval '2 minutes')
""").update();
        missing("idle", admin());
        assertThat(count("SELECT count(*) FROM web_connection WHERE expires_at<=now() AND last_seen_at=created_at"))
                .isOne();
        String fresh = register(admin(), true);
        poll(fresh, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        mvc.perform(get("/me/notification/notifications").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].notificationId").value("n-alarm"))
                .andExpect(jsonPath("$.data[0].kind").value("COMM_OUTAGE"))
                .andExpect(jsonPath("$.data[0].isRead").value(false));
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 E3 미전달이 확인된 일시 실패는 재시도 시각부터 한 번만 전달한다")
    void retry() throws Exception {
        String id = register(admin(), true);
        temporarilyFailed(id, "COMM_OUTAGE");
        poll(id, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        jdbc.sql("UPDATE delivery SET next_attempt_at=now()").update();
        poll(id, admin()).andExpect(jsonPath("$.data.popups.length()").value(1));
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='ACCEPTED' AND attempt_no=2"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='TEMP_FAILED' AND attempt_no=1"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE billing_operator SET is_conflicted=true",
                "UPDATE billing_operator SET status='STOPPED',state_version=8",
                "UPDATE billing_operator SET state_version=9",
                "DELETE FROM billing_operator",
                "UPDATE billing_assignment SET assignment_no=4,operator_id=NULL,assigned_state_version=NULL",
                "UPDATE billing_assignment SET assignment_no=4,operator_id='other'",
                "DELETE FROM billing_assignment"
            })
    @DisplayName("API-NTF-10 NF-NTF-46·51 청구 상태 충돌·중지·재개·사본 누락·배정 변경은 예전 팝업을 차단한다")
    void billingChanges(String change) throws Exception {
        var id = billing();
        jdbc.sql(change).update();
        poll(id, operator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(count("SELECT count(*) FROM delivery WHERE status='SKIPPED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM read_receipt")).isZero();
    }

    @Test
    @DisplayName("API-NTF-10 NF-NTF-06 응답 쓰기 중 연결이 끊기면 결과 불명으로 끝내고 새 팝업만 전달한다")
    void interrupted() throws Exception {
        var id = register(admin(), true);
        pending(id, "lost", "COMM_OUTAGE");
        var user = new CurrentUser("admin", TENANT_MASTER, new TenantId("001"), "s1", null, null, null, null);
        var broken = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
            @Override
            public void flushBuffer() throws IOException {
                throw new IOException("연결 종료");
            }
        };
        assertThatThrownBy(() -> controller.poll(user, id, new MockHttpServletRequest(), broken))
                .isInstanceOf(IOException.class);
        pending(id, "new", "COMM_OUTAGE");
        poll(id, admin())
                .andExpect(jsonPath("$.data.popups.length()").value(1))
                .andExpect(jsonPath("$.data.popups[0].notificationId").value("n-new"));
        assertThat(count("SELECT count(*) FROM delivery WHERE delivery_id='lost' AND status='UNKNOWN'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE delivery_id='lost' AND result='UNKNOWN'"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "POPUP_OFF | INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('op',false)",
                "ASSIGNMENT_CHANGED | UPDATE billing_assignment SET assignment_no=4,operator_id=NULL,assigned_state_version=NULL",
                "ASSIGNMENT_CHANGED | UPDATE billing_assignment SET assignment_no=4,operator_id='other'",
                "VERSION_MISMATCH | UPDATE billing_operator SET status='STOPPED',state_version=8",
                "VERSION_MISMATCH | UPDATE billing_operator SET state_version=9"
            })
    @DisplayName("API-NTF-10 F-NTF-03 4단계. 조회 전 생략된 대기·일시 실패 건마다 이전 이력 다음에 사유를 한 번만 남긴다")
    void skippedBeforePoll(String reason, String change) throws Exception {
        String id = billing();
        temporarilyFailed(id, "BIL_DIFF_REFUND_UNCONFIRMED");

        jdbc.sql(change).update();
        assertThat(count("SELECT count(*) FROM delivery WHERE status='SKIPPED' AND next_attempt_at IS NULL"))
                .isEqualTo(2);
        assertThat(jdbc.sql("""
SELECT delivery_id FROM delivery_attempt WHERE result='SKIPPED' AND reason=? AND tenant_id='001'
 AND finished_at>=attempted_at AND attempt_no=CASE WHEN delivery_id='retry' THEN 2 ELSE 1 END
""").param(reason).query(String.class).list()).containsExactlyInAnyOrder("bill", "retry");

        jdbc.sql("UPDATE billing_operator SET status='ACTIVE',state_version=10").update();
        jdbc.sql("UPDATE web_preference SET is_popup_enabled=true").update();
        jdbc.sql("UPDATE billing_assignment SET assignment_no=5,operator_id='op',assigned_state_version=10")
                .update();
        poll(id, operator()).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(
                        count(
                                "SELECT count(*) FROM delivery_attempt WHERE delivery_id='retry' AND attempt_no=1 AND result='TEMP_FAILED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt")).isEqualTo(3);
    }

    @Test
    @DisplayName("API-NTF-09·10 NF-NTF-07 재접속 때 만료된 이전 접속만 정리하고 열려 있는 다른 탭은 유지한다")
    void reconnect() throws Exception {
        var old = register(admin(), true);
        var active = register(admin(), true);
        pending(old, "old", "COMM_OUTAGE");
        pending(active, "active", "COMM_OUTAGE");
        temporarilyFailed(old, "COMM_OUTAGE");
        jdbc.sql("UPDATE web_connection SET expires_at=clock_timestamp() WHERE connection_id=?")
                .param(old)
                .update();
        var fresh = register(admin(), true);
        assertThat(count(
                        "SELECT count(*) FROM delivery_attempt WHERE delivery_id='old' AND reason='CONNECTION_CLOSED'"))
                .isOne();
        poll(fresh, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        poll(active, admin())
                .andExpect(jsonPath("$.data.popups[0].notificationId").value("n-active"));
        missing(old, admin());
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE delivery_id='old'"))
                .isOne();
        assertThat(
                        count(
                                "SELECT count(*) FROM delivery_attempt WHERE delivery_id='retry' AND attempt_no=2 AND reason='CONNECTION_CLOSED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM inbox_item WHERE request_id='retry'"))
                .isOne();
    }

    @Test
    @DisplayName("API-NTF-10 NF-NTF-51 최신 배정의 계정과 순서가 같아도 배정 당시 버전만 다르면 생략한다")
    void assignmentVersion() throws Exception {
        var id = billing();
        jdbc.sql("DELETE FROM billing_assignment").update();
        jdbc.sql("""
INSERT INTO billing_assignment(task_id,tenant_id,assignment_no,operator_id,assigned_state_version,assigned_at)
VALUES ('task','001',3,'op',6,now())
""").update();
        poll(id, operator()).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='SKIPPED' AND reason='VERSION_MISMATCH'"))
                .isOne();
    }

    @Test
    @DisplayName("API-NTF-10 NF-NTF-06 응답을 쓴 직후 설정 변경으로 접수를 확정하지 못해도 재전송하지 않는다")
    void confirmationFailure() throws Exception {
        var id = register(admin(), true);
        pending(id, "uncertain", "COMM_OUTAGE");
        var user = new CurrentUser("admin", TENANT_MASTER, new TenantId("001"), "s1", null, null, null, null);
        var response = new MockHttpServletResponse();
        controller.poll(user, id, new MockHttpServletRequest(), new HttpServletResponseWrapper(response) {
            @Override
            public void flushBuffer() throws IOException {
                super.flushBuffer();
                jdbc.sql("INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('admin',false)")
                        .update();
            }
        });
        assertThat(json.readTree(response.getContentAsByteArray())
                        .at("/data/popups/0/notificationId")
                        .asString())
                .isEqualTo("n-uncertain");
        jdbc.sql("UPDATE web_preference SET is_popup_enabled=true").update();
        poll(id, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(count("SELECT count(*) FROM delivery WHERE status='UNKNOWN'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='UNKNOWN'"))
                .isOne();
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 E3 설정 변경이 이미 잠근 대기 건은 조회가 기다리거나 가져가지 않는다")
    void concurrentDisable() throws Exception {
        var id = register(admin(), true);
        pending(id, "first", "COMM_OUTAGE");
        pending(id, "second", "COMM_OUTAGE");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var off = workers.submit(() -> transactions.executeWithoutResult(tx -> {
                jdbc.sql("INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('admin',false)")
                        .update();
                locked.countDown();
                try {
                    assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            }));
            try {
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                poll(id, admin())
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.popups").isEmpty());
            } finally {
                release.countDown();
            }
            off.get(15, TimeUnit.SECONDS);
        }
        assertThat(count("SELECT count(*) FROM delivery WHERE status='SKIPPED'"))
                .isEqualTo(2);
        jdbc.sql("UPDATE web_preference SET is_popup_enabled=false").update();
        jdbc.sql("UPDATE web_preference SET is_popup_enabled=true").update();
        poll(id, admin()).andExpect(jsonPath("$.data.popups").isEmpty());
        assertThat(
                        count(
                                "SELECT count(*) FROM delivery_attempt WHERE result='SKIPPED' AND reason='POPUP_OFF' AND attempt_no=1"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM delivery_attempt")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 동시 조회 두 건은 팝업과 접수 기록을 한 번만 남긴다")
    void concurrent() throws Exception {
        String id = register(admin(), true);
        pending(id, "single", "COMM_OUTAGE");
        var gate = new CyclicBarrier(2);
        Callable<Integer> receive = () -> {
            gate.await(10, TimeUnit.SECONDS);
            var bytes = poll(id, admin())
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            return json.readTree(bytes).at("/data/popups").size();
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(receive);
            var b = workers.submit(receive);
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(1, 0);
        }
        assertThat(count("SELECT count(*) FROM delivery_attempt WHERE result='ACCEPTED'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM delivery_attempt")).isOne();
    }
}
