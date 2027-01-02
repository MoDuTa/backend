package com.moduta.notification.notice;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.notification.application.notice.PostNotice;
import com.moduta.notification.application.notice.dto.PostNoticeCommand;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-05 공지 게시·열람·삭제 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class NoticeWriteIntegrationTest {
    private static final String PATH = "/central/notification/notices";
    private static final String GENERAL = """
        {"noticeType":"GENERAL","title":"점검","body":"안내"}
        """;
    private static final String IMPORTANT = """
        {"noticeType":"IMPORTANT","title":"점검","body":"안내",
         "audience":{"tenantIds":["001","002","001"],"roles":["DRIVER","CITIZEN","DRIVER"],
                     "sources":["RENTAL","BILLING","RENTAL"]}}
        """;
    private static final String ID = "0193d4e7-1da0-7fa4-a501-f4c7b1637201";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-20T10:00:00.123456+09:00");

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
    TransactionTemplate transaction;

    @Autowired
    PostNotice postNotice;

    private TrustedRequests master(String name) {
        return fromGateway().user(CENTRAL_MASTER, name).header("X-Session-ID", "session");
    }

    private ResultActions submit(String key, String request) throws Exception {
        return mvc.perform(post(PATH)
                .with(master("poster").idempotencyKey(key))
                .contentType("application/json")
                .content(request));
    }

    private JsonNode data(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsByteArray())
                .get("data");
    }

    private JsonNode publish(String key, String request) throws Exception {
        return data(submit(key, request)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("POSTED")));
    }

    private JsonNode remove(String id, String actor) throws Exception {
        return data(mvc.perform(delete(PATH + "/" + id).with(master(actor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REMOVED"))
                .andExpect(jsonPath("$.data.noticeId").value(id)));
    }

    @Test
    @DisplayName("API-NTF-13·14 일반 공지는 개인 발송 없이 전체에 게시하고 A2 삭제 후 다시 게시하지 않는다")
    void general() throws Exception {
        JsonNode result = publish("one", GENERAL);
        String id = result.get("noticeId").asString();
        assertThat(result.get("noticeType").asString()).isEqualTo("GENERAL");
        assertThat(result.get("isPersonalSendStarted").asBoolean()).isFalse();
        assertThat(result.size()).isEqualTo(5);
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM audience_source")
                        .query(Integer.class)
                        .single())
                .isZero();
        mvc.perform(get("/me/notification/notices/" + id).with(fromGateway().user(ACCOUNT_OPERATOR, "reader")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("점검"));
        var removed = remove(id, "operator");
        assertThat(remove(id, "another")).isEqualTo(removed);
        assertThat(publish("one", GENERAL)).isEqualTo(result);
        assertThat(jdbc.sql("SELECT posted_by,removed_by,status FROM notice")
                        .query()
                        .singleRow())
                .containsEntry("posted_by", "poster")
                .containsEntry("removed_by", "operator")
                .containsEntry("status", "REMOVED");
        mvc.perform(get("/me/notification/notices/" + id).with(master("poster")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NTF_NOTICE_REMOVED"));
    }

    private <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<T> a = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            Future<T> b = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("API-NTF-13 P1 EV-NTF-02 동시 게시·재시도에 제공처·지역별 한 건, 다른 본문은 409")
    void idempotentAudience() throws Exception {
        var results = race(() -> publish("two", IMPORTANT), () -> publish("two", IMPORTANT));
        JsonNode result = results.getFirst();
        assertThat(results.getLast()).isEqualTo(result);
        assertThat(publish("two", IMPORTANT)).isEqualTo(result);
        assertThat(result.get("isPersonalSendStarted").asBoolean()).isTrue();
        submit("two", IMPORTANT.replace("안내", "변경"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NTF_IDEMPOTENCY_KEY_CONFLICT"));
        String id = result.get("noticeId").asString();
        assertThat(jdbc.sql("SELECT notice_id FROM notice").query(String.class).single())
                .isEqualTo(id);
        var keys = jdbc.sql(
                        "SELECT source_service||'/'||scope_key FROM audience_source WHERE notice_id=? AND batch_total IS NULL")
                .param(id)
                .query(String.class)
                .list();
        assertThat(keys)
                .containsExactlyInAnyOrder(
                        "RENTAL/001:CITIZEN:RIDING",
                        "RENTAL/002:CITIZEN:RIDING",
                        "BILLING/001:CITIZEN:PASS_HOLDER",
                        "BILLING/002:CITIZEN:PASS_HOLDER",
                        "ACCOUNT/001:DRIVER:AFFILIATED",
                        "ACCOUNT/002:DRIVER:AFFILIATED");
        var events = OutboxEvents.all(jdbc);
        assertThat(events).hasSize(6).allSatisfy(e -> {
            assertThat(e.topic()).isEqualTo("central.notification.notice-audience-requested");
            assertThat(e.eventType()).isEqualTo("EV-NTF-02");
            assertThat(e.schemaVersion()).isOne();
            assertThat(e.messageKey()).isEqualTo(id);
            var p = e.payload();
            assertThat(p.size()).isEqualTo(9);
            assertThat(p.get("noticeId").asString()).isEqualTo(id);
            assertThat(p.get("requestType").asString()).isEqualTo("FIRST");
            assertThat(p.get("missingBatchNos").size()).isZero();
            assertThat(p.get("tenantId").asString()).isEqualTo(e.tenantId());
            assertThat(p.get("scopeKey").asString())
                    .startsWith(e.tenantId() + ":" + p.get("role").asString() + ":");
            assertThat(p.get("postedAt")).isEqualTo(result.get("postedAt"));
            assertThat(OffsetDateTime.parse(p.get("validUntil").asString())).isEqualTo(NOW.plusDays(1));
        });
        assertThat(events)
                .extracting(e -> e.payload().get("sourceService").asString() + "/"
                        + e.payload().get("scopeKey").asString())
                .containsExactlyInAnyOrderElementsOf(keys);
        mvc.perform(get("/me/notification/notices/" + id).with(master("poster")))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("API-NTF-13 F-NTF-05 P1 전국 Rental만 지정하면 대상 수집을 시작하되 요청은 보류한다")
    void nationalRentalOnly() throws Exception {
        var result = publish("national", """
            {"noticeType":"IMPORTANT","title":"점검","body":"안내",
             "audience":{"tenantIds":[],"roles":["CITIZEN"],"sources":["RENTAL"]}}
            """);
        assertThat(result.get("isPersonalSendStarted").asBoolean()).isTrue();
        assertThat(jdbc.sql("""
            SELECT source_service,scope_key,tenant_id,batch_total FROM audience_source WHERE notice_id=?
            """)
                        .param(result.get("noticeId").asString())
                        .query()
                        .singleRow())
                .containsEntry("source_service", "RENTAL")
                .containsEntry("scope_key", "ALL:CITIZEN:RIDING")
                .containsEntry("tenant_id", null)
                .containsEntry("batch_total", null);
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("API-NTF-13 EV-NTF-02 기사만 전국 지정하면 시민 제공처 없이 소속 기사와 명시한 기한만 요청한다")
    void nationwide() throws Exception {
        publish("driver", """
            {"noticeType":"IMPORTANT","title":"작업 중단","body":"안내","audience":{"roles":["DRIVER"],"tenantIds":[]},
            "sendValidUntil":"2026-12-20T12:00:00+09:00"}
            """);
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(e -> {
            assertThat(e.tenantId()).isNull();
            assertThat(e.payload().path("tenantId").isNull()).isTrue();
            assertThat(e.payload().get("scopeKey").asString()).isEqualTo("ALL:DRIVER:AFFILIATED");
            assertThat(OffsetDateTime.parse(e.payload().get("validUntil").asString()))
                    .isEqualTo("2026-12-20T12:00:00+09:00");
        });
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{}|tenantIds",
                "{\"roles\":[\"DRIVER\"]}|tenantIds",
                "{\"tenantIds\":[],\"roles\":[]}|roles",
                "{\"tenantIds\":[\"001\"],\"roles\":[\"CITIZEN\"],\"sources\":[]}|sources"
            })
    @DisplayName("API-NTF-13 F-NTF-05 E2 누락된 범위를 알리고 게시와 요청을 모두 막는다")
    void missingScope(String audience, String field) throws Exception {
        submit("missing", GENERAL.replace("GENERAL", "IMPORTANT").replace("}", ",\"audience\":" + audience + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_NOTICE_SCOPE_REQUIRED"))
                .andExpect(jsonPath("$.message", containsString(field)));
        noPublication();
    }

    @Test
    @DisplayName("F-NTF-05 P1 게시를 롤백하면 대상 범위와 EV-NTF-02도 남지 않는다")
    void rollback() {
        transaction.executeWithoutResult(tx -> {
            postNotice.execute(PostNoticeCommand.builder()
                    .noticeType("IMPORTANT")
                    .title("점검")
                    .body("안내")
                    .postedBy("poster")
                    .roles(List.of("DRIVER"))
                    .tenantIds(List.of("001"))
                    .build());
            assertThat(OutboxEvents.all(jdbc)).hasSize(1);
            tx.setRollbackOnly();
        });
        noPublication();
    }

    private void noPublication() {
        assertThat(jdbc.sql("SELECT count(*) FROM notice").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM audience_source")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("API-NTF-13 D-NTF-54 제목·본문·유형·지역·역할·서비스·기한 오류는 게시하지 않는다")
    void invalid() throws Exception {
        var invalid = List.of(
                GENERAL.replace("GENERAL", "TERMS"),
                GENERAL.replace("GENERAL", "POLICY"),
                GENERAL.replace("점검", " "),
                GENERAL.replace("안내", ""),
                GENERAL.replace("점검", "가".repeat(201)),
                GENERAL.replace("안내", "가".repeat(20001)),
                IMPORTANT.replace("001", "000"),
                IMPORTANT.replace("DRIVER", "ROOT"),
                IMPORTANT.replace("RENTAL", "OTHER"),
                IMPORTANT.replace("001", "12"),
                IMPORTANT.replace("roles", "role"),
                GENERAL.replace("}", ",\"audience\":{\"roles\":[\"ACCOUNT_OPERATOR\",\"ROOT\"]}}"),
                GENERAL.replace("}", ",\"audience\":{\"roles\":[\"ACCOUNT_OPERATOR\"]}}"),
                IMPORTANT.replace("\"DRIVER\"", "null"),
                IMPORTANT.replace("\"001\"", "1"),
                IMPORTANT.replace(
                        "\"audience\"", "\"sendValidUntil\":\"2026-12-20T10:00:00.123456+09:00\",\"audience\""),
                IMPORTANT.replace("\"audience\"", "\"sendValidUntil\":\"bad\",\"audience\""));
        for (int n = 0; n < invalid.size(); n++) {
            submit("bad-" + n, invalid.get(n))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        }
        noPublication();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMS", "POLICY"})
    @DisplayName("API-NTF-14 없는 공지는 404, 약관과 정책 공지는 409로 거절한다")
    void policy(String type) throws Exception {
        mvc.perform(delete(PATH + "/" + ID).with(master("operator")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NTF_NOTICE_NOT_FOUND"));
        String tenant = type.equals("TERMS") ? null : "001";
        jdbc.sql("""
            INSERT INTO policy_receipt(reservation_id,version_id,change_no,action,tenant_id,result)
            VALUES ('reservation','version',1,'PUBLISH',?,'PENDING')
            """).param(tenant).update();
        jdbc.sql("""
            INSERT INTO notice(notice_id,notice_type,tenant_id,title,body,audience,status,posted_at,
                reservation_id,version_id,change_no,effective_at,document_ref)
            VALUES (?,?,?,'제목','정책','{}','POSTED',now(),'reservation','version',1,now(),'document')
            """).params(ID, type, tenant).update();
        mvc.perform(delete(PATH + "/" + ID).with(master("operator")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NTF_NOTICE_NOT_DELETABLE"));
        assertThat(jdbc.sql("SELECT status FROM notice").query(String.class).single())
                .isEqualTo("POSTED");
    }

    private void request(String id, String target) {
        jdbc.sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                occurred_at,requested_at,priority,payload,notice_id)
            VALUES (?,'NOTIFICATION','NTF_IMPORTANT_NOTICE',?,'001','APP',?,now(),now(),'BULK','{}',?)
            """).params(target, id, target, id).update();
    }

    private void inbox(String request) {
        jdbc.sql("""
            INSERT INTO inbox_item(notification_id,request_id,tenant_id,title,body,received_at)
            VALUES (?,?,'001','점검','안내',now())
            """).params(request, request).update();
    }

    private void push(String delivery, String status) {
        jdbc.sql("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,status,next_attempt_at)
            VALUES (?,'saved','001','PUSH',?,?,CASE WHEN ? IN ('PENDING','TEMP_FAILED') THEN now() END)
            """).params(delivery, delivery, status, status).update();
    }

    @Test
    @DisplayName("API-NTF-14 F-NTF-05 A2·F-NTF-03 E5 동시 삭제는 미발송과 재시도만 생략하고 기존 알림·시도는 보존한다")
    void removal() throws Exception {
        String id = publish("notice", IMPORTANT).get("noticeId").asString();
        request(id, "saved");
        request(id, "waiting");
        inbox("saved");
        push("new", "PENDING");
        push("retry", "TEMP_FAILED");
        push("sent", "ACCEPTED");
        push("uncertain", "UNKNOWN");
        jdbc.sql("""
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,result)
            VALUES ('retry',1,'001',now(),'TEMP_FAILED')
            """).update();
        var both = race(() -> remove(id, "first"), () -> remove(id, "second"));
        assertThat(both.getLast()).isEqualTo(both.getFirst());
        assertThat(jdbc.sql("SELECT notification_id FROM inbox_item")
                        .query(String.class)
                        .single())
                .isEqualTo("saved");
        assertThat(jdbc.sql("SELECT delivery_id FROM delivery WHERE status='SKIPPED' AND next_attempt_at IS NULL")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("new", "retry");
        assertThat(jdbc.sql("SELECT status FROM delivery WHERE status<>'SKIPPED'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("ACCEPTED", "UNKNOWN");
        // F-NTF-03 이미 시작한 시도의 접수 확인은 추가 전송이 아니다.
        assertThat(jdbc.sql("UPDATE delivery SET status='ACCEPTED' WHERE delivery_id='uncertain' AND status='UNKNOWN'")
                        .update())
                .isOne();
        assertThat(jdbc.sql(
                                "SELECT delivery_id||attempt_no FROM delivery_attempt WHERE reason='NOTICE_REMOVED' AND result='SKIPPED'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("new1", "retry2");
        assertThat(jdbc.sql("SELECT count(*) FROM delivery_attempt")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThatThrownBy(() -> request(id, "late")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> inbox("waiting")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> push("late", "PENDING")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE delivery SET status='PENDING' WHERE delivery_id='retry'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("""
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,result)
            VALUES ('retry',3,'001',now(),'PENDING')
            """).update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("API-NTF-14 F-NTF-05 A2 기존 비APP 발송도 한 번만 중단하고 다른 공지와 완료 건은 유지한다")
    void stopOnlyLinkedDeliveries() throws Exception {
        String id = publish("remove", IMPORTANT).get("noticeId").asString();
        String other = publish("keep", IMPORTANT).get("noticeId").asString();
        request(id, "saved");
        request(other, "other");
        inbox("saved");
        inbox("other");
        push("pending", "PENDING");
        push("failed", "PERM_FAILED");
        push("skipped", "SKIPPED");
        // 현재 공지 저장 경로는 APP만 쓰지만 기존 자료에는 다른 수신 형태도 연결될 수 있다.
        jdbc.sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,target_type,target_id,
                occurred_at,requested_at,priority,payload,notice_id)
            VALUES ('legacy','NOTIFICATION','NTF_IMPORTANT_NOTICE',?,'OPS','ROOT',now(),now(),'BULK','{}',?)
            """).params(id, id).update();
        jdbc.sql("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,status,next_attempt_at)
            VALUES ('legacy','legacy',NULL,'OPS','root','TEMP_FAILED',now()),
                   ('other','other','001','PUSH','other','PENDING',now())
            """).update();
        jdbc.sql("""
            INSERT INTO delivery_attempt(delivery_id,attempt_no,attempted_at,result)
            VALUES ('legacy',1,now(),'TEMP_FAILED')
            """).update();
        var unaffected = jdbc.sql(
                "SELECT * FROM delivery WHERE delivery_id IN ('other','failed','skipped') ORDER BY delivery_id");
        var inboxItems = jdbc.sql("SELECT * FROM inbox_item ORDER BY notification_id");
        var before = unaffected.query().listOfRows();
        var saved = inboxItems.query().listOfRows();

        var removed = remove(id, "first");
        assertThat(remove(id, "second")).isEqualTo(removed);

        assertThat(jdbc.sql("SELECT delivery_id FROM delivery WHERE status='SKIPPED' AND next_attempt_at IS NULL")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("pending", "legacy", "skipped");
        assertThat(jdbc.sql("""
                SELECT delivery_id,attempt_no,result,reason FROM delivery_attempt ORDER BY delivery_id,attempt_no
                """).query().listOfRows())
                .extracting(
                        row -> row.get("delivery_id"),
                        row -> row.get("attempt_no"),
                        row -> row.get("result"),
                        row -> row.get("reason"))
                .containsExactly(
                        tuple("legacy", 1, "TEMP_FAILED", null),
                        tuple("legacy", 2, "SKIPPED", "NOTICE_REMOVED"),
                        tuple("pending", 1, "SKIPPED", "NOTICE_REMOVED"));
        assertThat(unaffected.query().listOfRows()).isEqualTo(before);
        assertThat(inboxItems.query().listOfRows()).isEqualTo(saved);
    }

    @Test
    @DisplayName("F-NTF-05 A2 발송 예약과 삭제가 겹쳐도 삭제 뒤에 대기 중인 전달을 남기지 않는다")
    void raceDelivery() throws Exception {
        String id = publish("race", IMPORTANT).get("noticeId").asString();
        request(id, "saved");
        var saved = new CountDownLatch(1);
        var deleting = new CountDownLatch(1);
        race(
                () -> {
                    transaction.executeWithoutResult(tx -> {
                        push("new", "PENDING");
                        saved.countDown();
                        try {
                            assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(interrupted);
                        }
                    });
                    return true;
                },
                () -> {
                    assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();
                    deleting.countDown();
                    remove(id, "operator");
                    return true;
                });
        assertThat(jdbc.sql("SELECT status FROM delivery").query(String.class).single())
                .isEqualTo("SKIPPED");
    }
}
