package com.moduta.notification.inbox;

import static com.moduta.common.core.http.ModutaHeaders.ACCOUNT_STATUS_VERSION;
import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.notification.application.inbox.dto.InboxCommand.InboxKey;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-02 내 알림 확인. Gateway가 허용한 요청의 수신 범위와 계정별 읽음을 PostgreSQL에서 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class InboxIntegrationTest {
    private static final String PATH = "/me/notification/notifications";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-19T15:25:10.123456+09:00");
    private static final OffsetDateTime RECENT = NOW.minusMinutes(1);
    private static final String MISSING = "NTF_NOTIFICATION_NOT_FOUND";
    private static final String VERSION = "NTF_ACCOUNT_STATUS_VERSION_REQUIRED";
    private static final String FORBIDDEN = "NTF_ROLE_NOT_ALLOWED";

    // pod 시계와 독립적으로 경계 시각을 고정한다.
    @TestConfiguration(proxyBeanMethods = false)
    static class DbClock {
        @Bean
        DatabaseTime databaseTime() {
            return NOW::toInstant;
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    CursorCodec cursors;

    private TrustedRequests citizen() {
        return fromGateway().user(CITIZEN, "citizen");
    }

    private TrustedRequests manager(String user) {
        return fromGateway().user(TENANT_MASTER, user).userTenant(SEOUL);
    }

    private TrustedRequests operator(String user) {
        return fromGateway().user(BILLING_OPERATOR, user).header(ACCOUNT_STATUS_VERSION, "9");
    }

    private String save(String type, String target, String tenant, OffsetDateTime received) {
        return save(type, target, tenant, received, null, null);
    }

    private String save(
            String type, String target, String tenant, OffsetDateTime received, String task, String notice) {
        String id = next();
        boolean rental = type.equals("APP") && notice == null;
        String source = rental ? "RENTAL" : task != null ? "BILLING" : notice != null ? "NOTIFICATION" : "TENANT";
        String kind = rental
                ? "RETURN_DONE"
                : task != null
                        ? "BIL_MANUAL_CHECK"
                        : notice != null ? "NTF_IMPORTANT_NOTICE" : "TNT_ACTIVATION_ACCEPTED";
        String payload = rental ? """
                {"returnStationId":"station","endedAt":"2026-12-19T15:20:40+09:00","feeAmount":null,"lockReceivedAt":"2026-12-19T15:20:44+09:00"}
                """ : "{}";
        jdbc.sql("""
                INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                  occurred_at,requested_at,expires_at,priority,payload,business_ref,assignment_no,notice_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,'NORMAL',cast(? AS jsonb),?,?,?)
                """)
                .params(
                        id,
                        source,
                        kind,
                        id,
                        tenant,
                        type,
                        target,
                        received.minusMinutes(2),
                        received.minusMinutes(1),
                        received.plusSeconds(1),
                        payload,
                        rental ? "rental" : task,
                        task == null ? null : 1L,
                        notice)
                .update();
        jdbc.sql("""
                INSERT INTO inbox_item(notification_id,request_id,tenant_id,title,body,received_at)
                VALUES (?,?,?,'제목','저장된 본문',?)
                """).params(id, id, tenant, received).update();
        return id;
    }

    private ResultActions list(TrustedRequests who) throws Exception {
        return mvc.perform(get(PATH).with(who)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            REPORT | RPT_REPORT_CLOSED | {"closeReason":"INTAKE_DONE","channel":"INBOX"} | {"closeReason":"INTAKE_DONE"}
            REPORT | RPT_REPLY | {"changeKind":"EDIT","reportType":"BREAKDOWN","replySeq":2} | {"changeKind":"EDIT","reportType":"BREAKDOWN"}
            RENTAL | TENANT_STOPPED | {"tenantStatus":"PAUSED","appliedNo":3} | {"tenantStatus":"PAUSED"}
            MILEAGE | MIL_BUDGET_EXHAUSTED | {"targetMonth":"2026-12","tenantId":"001","remaining":"0","exhaustSeq":2} | {"targetMonth":"2026-12","tenantId":"001","remaining":"0"}
            FIELD_OPS | FOP_QUANTITY_CHANGED | {"newQty":2,"assignSeq":7} | {"newQty":2}
            STATION | STN_BEACON_INSPECTION_RECEIVED | {"stationId":"station","hadOpenInspection":false} | {"stationId":"station"}
            """)
    @DisplayName("API-NTF-08 문구용 값만 반환하고 발송 채널·차수·순서·팝업 판정값은 제외한다")
    void onlyMessageFields(String source, String kind, String payload, String expected) throws Exception {
        String id = next();
        record Recipient(String type, String target, TrustedRequests user) {}
        var recipient = switch (source) {
            case "MILEAGE" ->
                new Recipient("WEB_ROLE", "CENTRAL_MASTER", fromGateway().user(CENTRAL_MASTER, "admin"));
            case "STATION" -> new Recipient("WEB_ROLE", "TENANT_MASTER", manager("admin"));
            case "FIELD_OPS" ->
                new Recipient(
                        "APP", "driver", fromGateway().user(DRIVER, "driver").userTenant(SEOUL));
            default -> new Recipient("APP", "citizen", citizen());
        };
        jdbc.sql("""
                INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                  occurred_at,requested_at,priority,payload)
                VALUES (?,?,?,?,'001',?,?,?,?,'NORMAL',cast(? AS jsonb))
                """)
                .params(id, source, kind, id, recipient.type(), recipient.target(), RECENT, RECENT, payload)
                .update();
        jdbc.sql("""
                INSERT INTO inbox_item(notification_id,request_id,tenant_id,title,body,received_at)
                VALUES (?,?,'001','제목','내용',?)
                """).params(id, id, RECENT).update();
        var params = body(open(recipient.user(), id).andExpect(status().isOk()))
                .path("data")
                .path("params");
        assertThat(params).isEqualTo(json.readTree(expected));
    }

    private void count(TrustedRequests who, int expected) throws Exception {
        mvc.perform(get(PATH + "/unread-count").with(who))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(expected));
    }

    private ResultActions open(TrustedRequests who, String id) throws Exception {
        return mvc.perform(post(PATH + "/{id}/reads", id).with(who));
    }

    private void unavailable(TrustedRequests who, String id, String code) throws Exception {
        open(who, id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(content().string(not(containsString("저장된 본문"))));
    }

    private int receipts() {
        return jdbc.sql("SELECT count(*) FROM read_receipt")
                .query(Integer.class)
                .single();
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    @Test
    @DisplayName("API-NTF-06~08 F-NTF-02 기본·A1·A3 발송 만료 뒤에도 본인 알림과 미확정 요금을 보되 측정 시각은 숨긴다")
    void opensStoredNotification() throws Exception {
        String id = save("APP", "citizen", "001", RECENT);
        save("APP", "citizen", "002", RECENT.minusHours(1));
        String other = save("APP", "driver", "002", RECENT);
        var driver = fromGateway().user(DRIVER, "driver").userTenant(DAEJEON);
        count(driver, 1);
        list(driver).andExpect(jsonPath("$.data[0].notificationId").value(other));
        unavailable(driver, id, MISSING);
        unavailable(citizen(), other, MISSING);
        list(citizen())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].notificationId").value(id))
                .andExpect(jsonPath("$.data[0].receivedAt").value(RECENT.toString()))
                .andExpect(jsonPath("$.data[0].isRead").value(false))
                .andExpect(jsonPath("$.data[0].readAt").value(nullValue()))
                .andExpect(jsonPath("$.data[0].params").doesNotExist());
        count(citizen(), 2);
        assertThat(receipts()).isZero();
        open(citizen(), id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notificationId").value(id))
                .andExpect(jsonPath("$.data.sourceService").value("RENTAL"))
                .andExpect(jsonPath("$.data.kind").value("RETURN_DONE"))
                .andExpect(jsonPath("$.data.body").value("저장된 본문"))
                .andExpect(jsonPath("$.data.isFirstRead").value(true))
                .andExpect(jsonPath("$.data.readAt").value(NOW.toString()))
                .andExpect(jsonPath("$.data.unreadCount").value(1))
                .andExpect(jsonPath("$.data.linkStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.params.returnStationId").value("station"))
                .andExpect(jsonPath("$.data.params.feeAmount").value(nullValue()))
                .andExpect(content().string(not(containsString("lockReceivedAt"))));
        list(citizen())
                .andExpect(jsonPath("$.data[0].isRead").value(true))
                .andExpect(jsonPath("$.data[0].readAt").value(NOW.toString()));
        open(driver, other)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(0));
        count(citizen(), 1);
    }

    @Test
    @DisplayName("API-NTF-06~08 F-NTF-02 A2·E1 빈 목록·0건과 없는 알림은 읽음을 만들지 않는다")
    void emptyInbox() throws Exception {
        list(citizen()).andExpect(jsonPath("$.data").isEmpty());
        count(citizen(), 0);
        unavailable(citizen(), next(), MISSING);
        assertThat(receipts()).isZero();
    }

    @Test
    @DisplayName("API-NTF-06~08 NF-NTF-08 정확히 14일인 읽은 건과 안 읽은 건을 제외하고 다른 계정에는 만료도 숨긴다")
    void expirationAndScope() throws Exception {
        var cutoff = NOW.minusDays(14);
        String expired = save("APP", "citizen", "001", cutoff);
        String read = save("APP", "citizen", "001", cutoff);
        String visible = save("APP", "citizen", "001", cutoff.plusNanos(1000));
        jdbc.sql("INSERT INTO read_receipt(notification_id,account_id,tenant_id,read_at) VALUES (?,'citizen','001',?)")
                .params(read, RECENT)
                .update();
        count(citizen(), 1);
        list(citizen())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].notificationId").value(visible));
        unavailable(fromGateway().user(CITIZEN, "other"), expired, MISSING);
        unavailable(citizen(), expired, "NTF_NOTIFICATION_EXPIRED");
        unavailable(citizen(), read, "NTF_NOTIFICATION_EXPIRED");
        assertThat(receipts()).isOne();
        count(citizen(), 1);
        open(citizen(), visible)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(0));
    }

    @Test
    @DisplayName("API-NTF-06~08 NF-NTF-01·23 지자체 관할과 역할을 한정하고 공유 알림의 읽음은 계정별로 유지한다")
    void sharedInbox() throws Exception {
        String shared = save("WEB_ROLE", "TENANT_MASTER", "001", RECENT);
        String outside = save("WEB_ROLE", "TENANT_MASTER", "002", RECENT);
        String general = save("WEB_ROLE", "TENANT_GENERAL", "001", RECENT);
        var a = manager("a");
        var b = manager("b");
        count(a, 1);
        list(a).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].notificationId").value(shared));
        unavailable(a, outside, MISSING);
        unavailable(a, general, MISSING);
        unavailable(fromGateway().user(TENANT_GENERAL, "a").userTenant(SEOUL), shared, MISSING);
        unavailable(fromGateway().user(TENANT_MASTER, "a").userTenant(DAEJEON), shared, MISSING);
        open(a, shared)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.linkStatus").value("NONE"))
                .andExpect(jsonPath("$.data.params").isMap())
                .andExpect(jsonPath("$.data.params").isEmpty());
        count(a, 0);
        count(b, 1);
        list(b).andExpect(jsonPath("$.data[0].isRead").value(false));
        assertThat(receipts()).isOne();
        assertThat(jdbc.sql("SELECT tenant_id FROM read_receipt")
                        .query(String.class)
                        .single())
                .isEqualTo("001");
        open(b, shared)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isFirstRead").value(true));
        assertThat(receipts()).isEqualTo(2);
    }

    @Test
    @DisplayName("API-NTF-06~08 중앙은 같은 역할 전체를 보며 목록만 지자체로 좁힌다")
    void centralScope() throws Exception {
        var admin = fromGateway().user(CENTRAL_MASTER, "admin");
        String regional = save("WEB_ROLE", "CENTRAL_MASTER", "001", RECENT);
        String national = save("WEB_ROLE", "CENTRAL_MASTER", null, RECENT);
        String other = save("WEB_ROLE", "CENTRAL_GENERAL", "001", RECENT);
        count(admin, 2);
        list(admin).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get(PATH).with(admin).param("tenantId", "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].notificationId").value(regional));
        unavailable(admin, other, MISSING);
        open(admin, national)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(1));
        count(fromGateway().user(CENTRAL_GENERAL, "admin"), 1);
    }

    @Test
    @DisplayName("API-NTF-06 중앙 외 계정의 지자체 필터와 관할 없는 지자체 관리자의 조회를 거절한다")
    void invalidScope() throws Exception {
        for (var user : List.of(
                citizen(), manager("admin"), operator("op"), fromGateway().user(DRIVER, "driver"))) {
            mvc.perform(get(PATH).with(user).param("tenantId", "001"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(FORBIDDEN));
        }
        mvc.perform(get(PATH).with(fromGateway().user(TENANT_MASTER, "a"))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("API-NTF-06~08 청구 운영 담당자의 로그인 상태 버전이 없으면 읽거나 열 수 없다")
    void missingVersion() throws Exception {
        var user = fromGateway().user(BILLING_OPERATOR, "op");
        for (var request : List.of(get(PATH), get(PATH + "/unread-count"), post(PATH + "/" + next() + "/reads"))) {
            mvc.perform(request.with(user))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(VERSION));
        }
        assertThat(receipts()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RELEASED", "REASSIGNED"})
    @DisplayName("API-NTF-06~08 F-NTF-02 E2 해제·재배정된 청구 이력은 원래 담당자에게만 남고 업무로 연결하지 않는다")
    void formerOperator(String mark) throws Exception {
        String task = next();
        jdbc.sql("""
                INSERT INTO billing_assignment(task_id,tenant_id,assignment_no,operator_id,assigned_state_version,assigned_at)
                VALUES (?,'001',1,'op',7,?)
                """).params(task, RECENT).update();
        String id = save("WEB_OPERATOR", "op", "001", RECENT, task, null);
        boolean released = mark.equals("RELEASED");
        jdbc.sql("""
                UPDATE billing_assignment SET assignment_no=2, operator_id=?, assigned_state_version=?,assigned_at=?
                WHERE task_id=?
                """)
                .params(released ? null : "next", released ? null : 3L, NOW, task)
                .update();
        var op = operator("op");
        list(op).andExpect(jsonPath("$.data[0].markReason").value(mark))
                .andExpect(jsonPath("$.data[0].markedAt").isNotEmpty());
        count(op, 1);
        count(operator("next"), 0);
        unavailable(operator("next"), id, MISSING);
        unavailable(fromGateway().user(CENTRAL_MASTER, "op"), id, MISSING);
        open(op, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.linkStatus").value(mark))
                .andExpect(jsonPath("$.data.markReason").value(mark))
                .andExpect(jsonPath("$.data.unreadCount").value(0));
    }

    private ResultActions pageAfter(String receivedAt) throws Exception {
        var key = new InboxKey(OffsetDateTime.parse(receivedAt), next());
        String cursor = cursors.encode(key, "citizen", CITIZEN, null, null);
        return mvc.perform(get(PATH).with(citizen()).param("cursor", cursor));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "-4713-11-23T23:59:59.999999Z",
                "+294277-01-01T00:00:00Z",
                "+1000000-01-01T00:00:00Z",
                "-4713-11-24T08:59:59.999999+09:00",
                "+294276-12-31T23:59:59.999999999Z"
            })
    @DisplayName("API-NTF-06 PostgreSQL 시각 범위를 벗어난 커서는 400으로 거절한다")
    void invalidCursorTime(String receivedAt) throws Exception {
        pageAfter(receivedAt)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"-4713-11-24T00:00:00Z", "+294276-12-31T23:59:59.999999Z", "+294277-01-01T08:59:59.999999+09:00"
            })
    @DisplayName("API-NTF-06 PostgreSQL이 저장할 수 있는 양 끝 시각은 커서로 허용한다")
    void validCursorTime(String receivedAt) throws Exception {
        pageAfter(receivedAt).andExpect(status().isOk());
    }

    @Test
    @DisplayName("API-NTF-06 동시각 알림을 번호 오름차순으로 이어 보고 다른 계정과 다른 조건의 커서는 거절한다")
    void pages() throws Exception {
        var admin = fromGateway().user(CENTRAL_GENERAL, "admin");
        String older = save("WEB_ROLE", "CENTRAL_GENERAL", "001", RECENT.minusNanos(1000));
        String first = save("WEB_ROLE", "CENTRAL_GENERAL", "001", RECENT);
        String second = save("WEB_ROLE", "CENTRAL_GENERAL", "001", RECENT);
        String third = save("WEB_ROLE", "CENTRAL_GENERAL", "001", RECENT);
        var initial = mvc.perform(get(PATH).with(admin).param("tenantId", "001").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].notificationId").value(contains(first, second)));
        String cursor = body(initial).path("page").path("nextCursor").asString();
        mvc.perform(get(PATH)
                        .with(admin)
                        .param("tenantId", "001")
                        .param("size", "2")
                        .param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].notificationId").value(contains(third, older)))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
        mvc.perform(get(PATH).with(admin).param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        mvc.perform(get(PATH)
                        .with(fromGateway().user(CENTRAL_GENERAL, "other"))
                        .param("tenantId", "001")
                        .param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        assertThat(receipts()).isZero();
    }

    @Test
    @DisplayName("API-NTF-08 F-NTF-02 E2 게시 종료된 중요 공지의 개인 알림은 읽음을 유지하고 이전 읽은 시각으로 답한다")
    void removedNotice() throws Exception {
        String notice = next();
        jdbc.sql("""
                INSERT INTO notice(notice_id,notice_type,title,body,audience,posted_at,status)
                VALUES (?,'IMPORTANT','공지','내용','{}',?,'POSTED')
                """).params(notice, RECENT.minusMinutes(1)).update();
        String id = save("APP", "citizen", null, RECENT, null, notice);
        jdbc.sql("UPDATE notice SET status='REMOVED', removed_at=? WHERE notice_id=?")
                .params(NOW, notice)
                .update();
        jdbc.sql("INSERT INTO read_receipt(notification_id,account_id,read_at) VALUES (?,'citizen',?)")
                .params(id, RECENT)
                .update();
        open(citizen(), id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeId").value(notice))
                .andExpect(jsonPath("$.data.linkStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.isFirstRead").value(false))
                .andExpect(jsonPath("$.data.readAt").value(RECENT.toString()))
                .andExpect(jsonPath("$.data.unreadCount").value(0));
    }

    @Test
    @DisplayName("API-NTF-08 F-NTF-02 A1·NF-NTF-02 같은 알림을 동시에 열어도 최초 읽음은 한 번이다")
    void simultaneousReads() throws Exception {
        String id = save("APP", "citizen", "001", RECENT);
        save("APP", "citizen", "001", RECENT);
        var start = new CyclicBarrier(2);
        Callable<JsonNode> read = () -> {
            start.await(10, TimeUnit.SECONDS);
            return body(open(citizen(), id).andExpect(status().isOk())).path("data");
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(read);
            var b = pool.submit(read);
            var responses = List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
            assertThat(responses)
                    .extracting(r -> r.path("isFirstRead").asBoolean())
                    .containsExactlyInAnyOrder(true, false);
            for (var response : responses) {
                assertThat(response.path("readAt").asString()).isEqualTo(NOW.toString());
                assertThat(response.path("unreadCount").asInt()).isOne();
            }
        }
        assertThat(receipts()).isOne();
        count(citizen(), 1);
    }
}
