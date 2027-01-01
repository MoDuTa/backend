package com.moduta.notification.infra.event.consume.policynotice;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.application.policynotice.ApplyPolicyNotice;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

/** F-NTF-06 약관·정책 변경 공지 자동 게시·내림 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class PolicyNoticeRequestedHandlerTest {
    private static final String TOPIC = "central.policy.notice-requested";
    private static final String RESERVATION = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String TERMS = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String VERSION = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String NEXT = "0193d4e7-1da0-7fa4-a501-f4c7b1632013";
    private static final String LATEST = "0193d4e7-1da0-7fa4-a501-f4c7b1632014";

    @Autowired
    PolicyNoticeRequestedHandler handler;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @MockitoSpyBean
    BusinessNumbers numbers;

    @MockitoSpyBean
    Outbox outbox;

    private ObjectNode request(String action, long change, String version) {
        ObjectNode data =
                (ObjectNode) EventEnvelopes.of("EV-POL-04", "001", """
            {"documentType":"LOCAL","tenantId":"001","tenantName":"시험시",
            "reservationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061","previousVersionId":null,
            "effectiveAt":"2027-01-20T00:00:00+09:00","changeKind":"ADVERSE",
            "summary":"초과 요금 변경","removeReason":null}
            """).payload();
        data.put("versionId", version).put("changeNo", change).put("noticeAction", action);
        if ("REMOVE".equals(action)) {
            data.putNull("effectiveAt")
                    .putNull("changeKind")
                    .putNull("summary")
                    .putNull("documentRef")
                    .put("removeReason", "CANCELLED");
        } else data.put("documentRef", "/policy/documents/" + version);
        return data;
    }

    private ObjectNode publish() {
        return request("PUBLISH", 4, VERSION);
    }

    private ObjectNode terms() {
        return request("PUBLISH", 1, LATEST)
                .put("documentType", "TERMS")
                .putNull("tenantId")
                .putNull("tenantName")
                .put("reservationId", TERMS)
                .put("changeKind", "GENERAL");
    }

    private EventEnvelope event(ObjectNode data) {
        return EventEnvelopes.of("EV-POL-04", data.path("tenantId").asString(null), data.toString());
    }

    private void send(ObjectNode data) {
        var envelope = event(data);
        handler.handle(envelope, TOPIC, envelope.tenantId() == null ? "TERMS" : envelope.tenantId());
    }

    private List<String> active() {
        return jdbc.sql("SELECT version_id FROM notice WHERE status='POSTED' ORDER BY change_no")
                .query(String.class)
                .list();
    }

    private List<String> results() {
        return jdbc.sql("SELECT result FROM policy_receipt ORDER BY change_no")
                .query(String.class)
                .list();
    }

    @Test
    @DisplayName("F-NTF-06 NF-NTF-12·15 약관과 지역 공지는 열람 범위가 다르고 개인 발송 없이 EV-NTF-01로 회신한다")
    void publishAndReply() throws Exception {
        var request = event(publish());
        handler.handle(request, TOPIC, "001");
        send(terms());
        var replies = OutboxEvents.all(jdbc);
        assertThat(replies).hasSize(2).allSatisfy(r -> {
            assertThat(r.eventType()).isEqualTo("EV-NTF-01");
            assertThat(r.schemaVersion()).isOne();
            assertThat(r.topic()).isEqualTo("central.notification.policy-notice-processed");
            assertThat(r.status()).isEqualTo("PENDING");
            assertThat(r.payload().get("reservationId").asString()).isEqualTo(r.messageKey());
            assertThat(r.payload().get("result").asString()).isEqualTo("DONE");
        });
        var local = replies.getFirst();
        assertThat(local.messageKey()).isEqualTo(RESERVATION);
        assertThat(local.tenantId()).isEqualTo("001");
        var reply = local.payload();
        for (String key : List.of("versionId", "changeNo", "noticeAction", "tenantId")) {
            assertThat(reply.get(key)).isEqualTo(request.payload().get(key));
        }
        assertThat(OffsetDateTime.parse(reply.get("processedAt").asString()))
                .isEqualTo(jdbc.sql(
                                "SELECT processed_at FROM policy_receipt WHERE tenant_id='001' AND replied_at>=processed_at")
                        .query(OffsetDateTime.class)
                        .single());
        var platform = replies.getLast();
        assertThat(platform.messageKey()).isEqualTo(TERMS);
        assertThat(platform.tenantId()).isNull();
        assertThat(platform.payload().path("tenantId").asString(null)).isNull();
        String path = "/me/notification/notices/" + reply.get("noticeId").asString();
        mvc.perform(get(path).with(fromGateway().user(DRIVER, "reader").userTenant(new TenantId("001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeType").value("POLICY"))
                .andExpect(jsonPath("$.data.title").value("시험시 운영 정책 변경 안내"))
                .andExpect(jsonPath("$.data.body").value("[불리한 변경] 초과 요금 변경"))
                .andExpect(jsonPath("$.data.documentRef").value("/policy/documents/" + VERSION))
                .andExpect(jsonPath("$.data.effectiveAt").value("2027-01-20T00:00:00+09:00"));
        mvc.perform(get(path).with(fromGateway().user(DRIVER, "reader").userTenant(new TenantId("002"))))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).with(fromGateway().user(ACCOUNT_OPERATOR, "reader")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/me/notification/notices/"
                                + platform.payload().get("noticeId").asString())
                        .with(fromGateway().user(ACCOUNT_OPERATOR, "reader")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeType").value("TERMS"))
                .andExpect(jsonPath("$.data.body").value("초과 요금 변경"));
        assertThat(jdbc.sql("""
            SELECT (SELECT count(*) FROM send_request)+(SELECT count(*) FROM inbox_item)+
              (SELECT count(*) FROM delivery)+(SELECT count(*) FROM audience_source)
            """).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("F-NTF-06 E2 D-NTF-41 같은 이벤트를 거르고 회신 유실 후 새 이벤트에는 최초 결과만 다시 보낸다")
    void retry() {
        var first = event(publish().put("effectiveAt", "2026-12-01T00:00:00+09:00"));
        handler.handle(first, TOPIC, "001");
        handler.handle(first, TOPIC, "001");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        send(request("REMOVE", 5, VERSION));
        handler.handle(event(publish().put("tenantName", "새 이름")), TOPIC + ".notification-central.retry-1000", "001");
        var replies = OutboxEvents.all(jdbc);
        assertThat(replies).hasSize(3);
        assertThat(replies.getLast().eventId()).isNotEqualTo(replies.getFirst().eventId());
        assertThat(replies.getLast().payload()).isEqualTo(replies.getFirst().payload());
        assertThat(replies.get(1).payload().path("noticeId").asString(null)).isNull();
        assertThat(results()).containsExactly("DONE", "DONE");
        assertThat(active()).isEmpty();
    }

    @Test
    @DisplayName("F-NTF-06 E2 D-NTF-52 연속 교체가 역전되면 중간 버전을 건너뛰고 늦은 요청은 IGNORED로 재회신한다")
    void reversed() {
        send(publish());
        send(request("REPLACE", 8, LATEST).put("previousVersionId", NEXT).putNull("tenantName"));
        send(request("REPLACE", 6, NEXT));
        send(request("REPLACE", 6, NEXT));
        assertThat(results()).containsExactly("DONE", "IGNORED", "DONE");
        assertThat(active()).containsExactly(LATEST);
        assertThat(jdbc.sql("SELECT title FROM notice WHERE status='POSTED'")
                        .query(String.class)
                        .single())
                .isEqualTo("운영 정책 변경 안내");
        var replies = OutboxEvents.all(jdbc);
        assertThat(replies.getLast().payload()).isEqualTo(replies.get(2).payload());
        assertThat(replies.getLast().payload().get("result").asString()).isEqualTo("IGNORED");
        assertThat(replies.getLast().payload().path("noticeId").asString(null)).isNull();
    }

    @Test
    @DisplayName("F-NTF-06 NF-NTF-39 실제 종료로 지정한 예약만 내리고 지연된 과거 교체도 복원하지 않는다")
    void terminate() {
        send(terms());
        send(publish()
                .put("reservationId", NEXT)
                .put("versionId", NEXT)
                .put("documentRef", "/policy/documents/" + NEXT));
        send(request("REMOVE", 9, LATEST).put("removeReason", "TENANT_ENDED"));
        send(request("REPLACE", 8, LATEST));
        send(publish());
        assertThat(active()).containsExactly(LATEST, NEXT);
        assertThat(jdbc.sql("SELECT count(*) FROM notice WHERE reservation_id=?")
                        .param(RESERVATION)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(OutboxEvents.all(jdbc))
                .extracting(r -> r.payload().get("result").asString())
                .containsExactly("DONE", "DONE", "DONE", "IGNORED", "IGNORED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"effectiveAt", "summary", "changeKind", "documentRef"})
    @DisplayName("F-NTF-06 E1 필수 게시 정보 누락 시 이전 글을 유지하고 보완된 같은 업무로 교체한다")
    void incomplete(String field) {
        send(publish());
        var replacement = request("REPLACE", 6, NEXT);
        send(replacement.deepCopy().putNull(field));
        assertThat(active()).containsExactly(VERSION);
        assertThat(results()).containsExactly("DONE", "PENDING");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        send(replacement);
        assertThat(active()).containsExactly(NEXT);
        assertThat(results()).containsExactly("DONE", "DONE");
    }

    @Test
    @DisplayName("F-NTF-06 E1·E2 NF-NTF-37 보류 중 앞선 요청은 게시하지 않고 뒤의 취소 후 재요청도 복원하지 않는다")
    void superseded() {
        send(request("REPLACE", 6, NEXT).put("documentRef", "/policy/documents/" + VERSION));
        send(publish());
        assertThat(results()).containsExactly("IGNORED", "PENDING");
        send(request("REMOVE", 7, NEXT));
        send(request("REPLACE", 6, NEXT));
        assertThat(results()).containsExactly("IGNORED", "IGNORED", "DONE");
        assertThat(active()).isEmpty();
    }

    @Test
    @DisplayName("F-NTF-06 E1 예약 관할이나 동일 순서의 작업·버전 충돌은 기존 기록과 회신을 건드리지 않는다")
    void conflict() {
        send(publish());
        send(request("REMOVE", 4, VERSION));
        send(request("PUBLISH", 4, NEXT));
        send(request("REMOVE", 7, VERSION).put("tenantId", "002"));
        send(terms().put("reservationId", RESERVATION).put("changeNo", 6));
        assertThat(active()).containsExactly(VERSION);
        assertThat(results()).containsExactly("DONE");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
    }

    @Test
    @DisplayName("EV-POL-04 E1 발행 토픽·키·판·이벤트 종류·관할·예약·버전·순서·작업이 잘못되면 기록하지 않는다")
    void invalid() {
        var valid = event(publish());
        assertThatThrownBy(() -> handler.handle(valid, "central.account.notice-requested", "001"))
                .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> handler.handle(valid, TOPIC, "002")).isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> handler.handle(event(terms()), TOPIC, null))
                .isInstanceOf(UnreadableEventException.class);
        for (var bad : List.of(
                EventEnvelopes.of("EV-POL-03", "001", publish().toString()),
                new EventEnvelope(valid.eventId(), "EV-POL-04", 2, valid.occurredAt(), "001", valid.payload()),
                EventEnvelopes.of(
                        "EV-POL-04", "001", publish().put("tenantId", "002").toString()),
                event(publish().put("documentType", "TERMS")),
                event(publish().put("tenantId", "000")),
                event(publish().put("versionId", "x")),
                event(publish().putNull("reservationId")),
                event(publish().put("changeNo", 0)),
                event(publish().put("changeNo", 1.5)),
                event(publish().put("changeNo", 9007199254740992L)),
                event(publish().put("changeNo", "4")),
                event(publish().put("noticeAction", "REGISTER")),
                event(request("REMOVE", 5, VERSION).put("removeReason", "SCHEDULED")))) {
            assertThatThrownBy(() -> handler.handle(bad, TOPIC, bad.tenantId()))
                    .isInstanceOf(UnreadableEventException.class);
        }
        assertThat(results()).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        handler.handle(valid, TOPIC, "001");
        assertThat(active()).containsExactly(VERSION);
    }

    @Test
    @DisplayName("F-NTF-06 E1 NF-NTF-12 교체 중 새 글 번호가 충돌하면 이전 글 내림을 되돌리고 보류 후 복구한다")
    void postFailure() {
        send(publish());
        String existingId =
                jdbc.sql("SELECT notice_id FROM notice").query(String.class).single();
        doReturn(existingId).when(numbers).next();
        send(request("REPLACE", 6, NEXT));
        assertThat(active()).containsExactly(VERSION);
        assertThat(results()).containsExactly("DONE", "PENDING");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        doCallRealMethod().when(numbers).next();
        send(request("REPLACE", 6, NEXT));
        assertThat(active()).containsExactly(NEXT);
        assertThat(results()).containsExactly("DONE", "DONE");
    }

    @Test
    @DisplayName("F-NTF-06 E1 앞선 글만 내려간 교체는 새 글만 한 번 게시하고 최초 결과를 유지한다")
    void resumePartialReplacement() {
        send(publish());
        send(request("REPLACE", 6, NEXT).putNull("summary"));
        jdbc.sql("UPDATE notice SET status='REMOVED', removed_at=clock_timestamp() WHERE version_id=?")
                .param(VERSION)
                .update();
        send(request("REPLACE", 6, NEXT));
        send(request("REPLACE", 6, NEXT));
        assertThat(active()).containsExactly(NEXT);
        assertThat(results()).containsExactly("DONE", "DONE");
        var replies = OutboxEvents.all(jdbc);
        assertThat(replies).hasSize(3);
        assertThat(replies.getLast().payload()).isEqualTo(replies.get(1).payload());
    }

    @Test
    @DisplayName("F-NTF-06 E1 내림 중 행 잠금 대기가 만료되면 보류하고 회신 없이 재요청을 기다린다")
    void removeFailure(
            @Autowired DataSource dataSource,
            @Autowired TransactionTemplate transaction,
            @Autowired ApplyPolicyNotice apply)
            throws Exception {
        send(publish());
        try (var other = dataSource.getConnection();
                var statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("SELECT notice_id FROM notice FOR UPDATE");
            transaction.executeWithoutResult(status -> {
                jdbc.sql("SET LOCAL lock_timeout = '300ms'").update();
                apply.execute(new ApplyPolicyNotice.Command(RESERVATION, VERSION, 5, "REMOVE", "001", null));
            });
            other.rollback();
        }
        assertThat(active()).containsExactly(VERSION);
        assertThat(results()).containsExactly("DONE", "PENDING");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        send(request("REMOVE", 5, VERSION));
        assertThat(active()).isEmpty();
        assertThat(results()).containsExactly("DONE", "DONE");
        assertThat(OutboxEvents.all(jdbc)).hasSize(2);
    }

    @Test
    @DisplayName("F-NTF-06 E1 EV-NTF-01 저장 실패 시 중복 기록과 교체 전체를 되돌려 같은 봉투로 처리할 수 있다")
    void outboxFailure() {
        send(publish());
        var replacement = event(request("REPLACE", 6, NEXT));
        doThrow(new IllegalStateException("회신 실패"))
                .doCallRealMethod()
                .when(outbox)
                .add(any());
        assertThatThrownBy(() -> handler.handle(replacement, TOPIC, "001")).hasMessage("회신 실패");
        assertThat(active()).containsExactly(VERSION);
        assertThat(results()).containsExactly("DONE");
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        handler.handle(replacement, TOPIC, "001");
        assertThat(active()).containsExactly(NEXT);
        assertThat(results()).containsExactly("DONE", "DONE");
        assertThat(OutboxEvents.all(jdbc)).hasSize(2);
    }

    @Test
    @DisplayName("F-NTF-06 D-NTF-21 두 처리기가 첫 게시·교체·내림을 동시에 받아도 순서와 최초 회신이 유지된다")
    void concurrent() throws Exception {
        race(publish(), publish());
        assertThat(active()).containsExactly(VERSION);
        var replies = OutboxEvents.all(jdbc);
        assertThat(replies).hasSize(2);
        assertThat(replies.getFirst().payload()).isEqualTo(replies.getLast().payload());
        race(request("REPLACE", 6, NEXT), request("REPLACE", 8, LATEST));
        assertThat(active()).containsExactly(LATEST);
        race(request("REMOVE", 9, LATEST), request("REPLACE", 8, LATEST));
        assertThat(active()).isEmpty();
        assertThat(results()).hasSize(4).doesNotContain("PENDING");
        assertThat(OutboxEvents.all(jdbc)).hasSize(6);
    }

    private void race(ObjectNode left, ObjectNode right) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Void>> futures = new ArrayList<>();
            for (var data : List.of(left, right)) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    send(data);
                    return null;
                }));
            }
            for (var future : futures) future.get(20, TimeUnit.SECONDS);
        }
    }
}
