package com.moduta.policy;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.notice.RetryNotices;
import com.moduta.policy.application.terms.TermsChanges;
import com.moduta.policy.infra.event.consume.PolicyNoticeProcessedHandler;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-05 공지 완료 확인. 한 예약의 게시·교체·내림을 실제 저장 경로로 만든다. */
@IntegrationTest
@SpringBootTest
class NoticeDispatchIntegrationTest {
    @Autowired
    TermsChanges terms;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    RetryNotices retry;

    @Autowired
    PolicyNoticeProcessedHandler handler;

    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    DatabaseTime time;

    @MockitoSpyBean
    Outbox outbox;

    private static final OffsetDateTime PROCESSED = OffsetDateTime.parse("2026-12-28T10:00:03+09:00");

    private record Request(UUID eventId, Instant first, ObjectNode payload) {}

    private List<Request> originals;

    @BeforeEach
    void notices() {
        when(time.now()).thenReturn(PROCESSED.minusSeconds(3).toInstant());
        var initial = new TermsChanges.Command("REGISTER", null, null, null, null, null, "첫 원문", "최초", List.of());
        String base = json.valueToTree(terms.execute(initial, "admin", true))
                .at("/results/0/versionId")
                .asString();
        var at = Instant.now().plus(Duration.ofDays(15));
        var publish = new TermsChanges.Command("REGISTER", base, 1L, null, at, "GENERAL", "두 번째", "게시", List.of());
        String id = json.valueToTree(terms.execute(publish, "admin", true))
                .at("/results/0/reservationId")
                .asString();
        terms.execute(
                new TermsChanges.Command("REPLACE", base, 2L, id, at, "GENERAL", "세 번째", "교체", List.of()),
                "admin",
                true);
        terms.execute(
                new TermsChanges.Command("CANCEL", base, 3L, id, null, null, null, null, List.of()), "admin", true);
        originals = requests();
        assertThat(originals)
                .extracting(r -> r.payload().path("noticeAction").asString())
                .containsExactly("PUBLISH", "REPLACE", "REMOVE");
        when(time.now()).thenReturn(originals.getLast().first().plusSeconds(60));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    @DisplayName("D-POL-20 게시·교체·내림별 회신 유실 시 최초 시각과 업무 내용을 보존하고 복구 뒤 멈춘다")
    void missingReply(int missing) {
        for (int i = 2; i >= 0; i--) {
            if (i != missing) handler.handle(reply(i, "DONE"));
        }
        Request original = originals.get(missing);
        assertThat(original.first()).isEqualTo(PROCESSED.minusSeconds(3).toInstant());
        if (missing != 2) {
            assertThat(original.payload().path("effectiveAt").asString()).endsWith("+09:00");
        }
        jdbc.sql("DELETE FROM outbox_event WHERE event_type='EV-POL-04'").update();
        when(time.now()).thenReturn(original.first().plusSeconds(60).minusMillis(1));
        assertThat(retry.execute()).isZero();
        when(time.now()).thenReturn(original.first().plusSeconds(60));
        assertThat(retry.execute()).isOne();
        assertThat(retry.execute()).isZero();
        NoticeOutbox.markSent(jdbc);
        when(time.now()).thenReturn(original.first().plusSeconds(360));
        assertThat(retry.execute()).isOne();
        var sent = requests();
        assertThat(sent)
                .hasSize(2)
                .extracting(Request::eventId)
                .doesNotHaveDuplicates()
                .doesNotContain(original.eventId());
        assertThat(sent).allSatisfy(r -> {
            assertThat(r.payload()).isEqualTo(original.payload());
            assertThat(r.first()).isEqualTo(original.first());
        });
        handler.handle(reply(missing, missing == 2 ? "DONE" : "IGNORED"));
        when(time.now()).thenReturn(original.first().plus(Duration.ofDays(2)));
        assertThat(retry.execute()).isZero();
        assertThat(requests()).hasSize(2);
        assertThat(count("notice_dispatch WHERE completed_at IS NOT NULL AND next_attempt_at IS NULL"))
                .isEqualTo(3);
        assertThat(count("document_version WHERE reservation_id IS NOT NULL AND cancelled_at IS NULL"))
                .isZero();
        assertThat(count("policy_change")).isEqualTo(4);
    }

    @Test
    @DisplayName("EV-NTF-01 역순·중복 회신과 같은 작업의 새 봉투가 최초 처리 시각을 덮지 않는다")
    void duplicateAndReversed() {
        NoticeOutbox.markSent(jdbc);
        var removed = reply(2, "DONE");
        handler.handle(removed);
        handler.handle(removed);
        var delayed = reply(2, "DONE");
        ((ObjectNode) delayed.payload())
                .put("processedAt", PROCESSED.plusMinutes(5).toString());
        handler.handle(delayed);
        handler.handle(reply(0, "IGNORED"));
        assertThat(count("processed_event")).isEqualTo(3);
        assertThat(count("notice_dispatch WHERE completed_at IS NULL AND action='REPLACE'"))
                .isOne();
        assertThat(jdbc.sql("SELECT completed_at FROM notice_dispatch WHERE action='REMOVE'")
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(PROCESSED.toInstant());
        assertThat(retry.execute()).isOne();
        assertThat(requests())
                .extracting(r -> r.payload().path("noticeAction").asString())
                .containsExactly("PUBLISH", "REPLACE", "REPLACE", "REMOVE");
    }

    @Test
    @DisplayName("EV-NTF-01 예약·버전·순서·작업 중 하나만 달라도 다른 요청을 닫지 않는다")
    void wrongKey() {
        for (String field : List.of("reservationId", "versionId", "changeNo", "noticeAction")) {
            var event = reply(1, "DONE");
            ObjectNode payload = (ObjectNode) event.payload();
            if (field.equals("changeNo")) payload.put(field, 4);
            else if (field.equals("noticeAction")) payload.put(field, "REMOVE");
            else payload.put(field, "0193d4e7-1da0-7fa4-a501-f4c7b1632061");
            handler.handle(event);
        }
        assertThat(count("notice_dispatch WHERE completed_at IS NULL")).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"processedAt", "result", "changeNo", "noticeAction", "reservationId", "versionId"})
    @DisplayName("EV-NTF-01 잘못된 결과·시각·업무 키는 처리 완료로 기록하지 않는다")
    void malformed(String field) {
        var event = reply(1, "DONE");
        ObjectNode payload = (ObjectNode) event.payload();
        if (field.equals("changeNo")) payload.put(field, 3.5);
        else payload.put(field, "INVALID");
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(UnreadableEventException.class);
        assertThat(count("processed_event")).isZero();
        assertThat(count("notice_dispatch WHERE completed_at IS NULL")).isEqualTo(3);
    }

    @Test
    @DisplayName("D-POL-20 두 작업기가 동시에 실행해도 미회신만 한 번씩 발행하고 완료된 내림은 다시 보내지 않는다")
    void simultaneous() {
        NoticeOutbox.markSent(jdbc);
        var replies = ConcurrentCalls.twice(() -> {
            handler.handle(reply(2, "DONE"));
            return true;
        });
        assertThat(replies).allSatisfy(r -> assertThat(r.error()).isNull());
        var runs = ConcurrentCalls.twice(retry::execute);
        assertThat(runs).allSatisfy(r -> assertThat(r.error()).isNull());
        assertThat(requests())
                .extracting(r -> r.payload().path("noticeAction").asString())
                .containsExactly("PUBLISH", "PUBLISH", "REPLACE", "REPLACE", "REMOVE");
    }

    @Test
    @DisplayName("D-POL-20 회신을 반영 중인 행은 건너뛰고 다른 작업을 재전송한다")
    void lockedReply() {
        NoticeOutbox.markSent(jdbc);
        transaction.executeWithoutResult(status -> {
            jdbc.sql("UPDATE notice_dispatch SET completed_at = ? WHERE action='PUBLISH'")
                    .param(PROCESSED)
                    .update();
            var runs = ConcurrentCalls.twice(retry::execute);
            assertThat(runs).allSatisfy(r -> assertThat(r.error()).isNull());
        });
        assertThat(retry.execute()).isZero();
        assertThat(requests())
                .extracting(r -> r.payload().path("noticeAction").asString())
                .containsExactly("PUBLISH", "REPLACE", "REPLACE", "REMOVE", "REMOVE");
    }

    @Test
    @DisplayName("D-POL-20 아웃박스 저장 실패 시 재시도 시각과 앞선 발행을 함께 되돌린다")
    void rollback() {
        NoticeOutbox.markSent(jdbc);
        doCallRealMethod()
                .doThrow(new IllegalStateException("저장 실패"))
                .when(outbox)
                .add(any());
        assertThatThrownBy(retry::execute).isInstanceOf(IllegalStateException.class);
        assertThat(requests()).hasSize(3);
        assertThat(count("notice_dispatch WHERE next_attempt_at=first_requested_at+interval '1 minute'"))
                .isEqualTo(3);
    }

    @Test
    @DisplayName("D-POL-20 같은 시각에 기한이 된 101건은 한 회차에 각각 한 번씩 재요청한다")
    void moreThanOneBatch() {
        NoticeOutbox.markSent(jdbc);
        jdbc.sql("""
                INSERT INTO reservation_scope(reservation_id)
                SELECT '0193d4e7-1da0-7fa4-a501-' || lpad(i::text,12,'0') FROM generate_series(5,102) i
                """).update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,document_type,change_kind,body,summary,
                                             reservation_id,effective_at,recorded_status,change_no)
                SELECT '0193d4e7-1da0-7fa4-a502-' || lpad(i::text,12,'0'),'TERMS','GENERAL','원문','게시',
                       '0193d4e7-1da0-7fa4-a501-' || lpad(i::text,12,'0'),now()+(i-5)*interval '1 hour','PLANNED',i
                FROM generate_series(5,102) i
                """).update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,version_id,change_no,action)
                SELECT 'bulk-' || change_no,version_id,change_no,'REGISTER'
                FROM document_version WHERE change_no>=5 ORDER BY change_no
                """).update();
        jdbc.sql("""
                INSERT INTO notice_dispatch(change_id,reservation_id,version_id,change_no,action,first_requested_at,next_attempt_at)
                SELECT 'bulk-' || change_no,reservation_id,version_id,change_no,'PUBLISH',?,?
                FROM document_version WHERE change_no>=5
                """)
                .param(PROCESSED.minusSeconds(3))
                .param(PROCESSED.plusSeconds(57))
                .update();
        // 5번 변경은 방금 시행 시각이 됐다. 회신을 기다리는 중에도 유효해야 한다.
        assertThat(count("current_document WHERE change_no=5")).isOne();
        assertThat(retry.execute()).isEqualTo(101);
        assertThat(count("current_document WHERE change_no=5")).isOne();
        assertThat(retry.execute()).isZero();
        assertThat(requests()).hasSize(104);
        assertThat(count("notice_dispatch WHERE next_attempt_at=first_requested_at+interval '2 minutes'"))
                .isEqualTo(101);
    }

    @Test
    @DisplayName("D-POL-20 Kafka 전송 대기 중에는 복제하지 않고 같은 예약에서 발송된 작업만 재요청한다")
    void pendingDelivery() {
        assertThat(retry.execute()).isZero();
        when(time.now()).thenReturn(PROCESSED.plusMinutes(10).toInstant());
        assertThat(retry.execute()).isZero();
        assertThat(requests()).hasSize(3);

        jdbc.sql("""
                UPDATE outbox_event SET status='SENT', next_attempt_at=NULL, sent_at=now()
                WHERE event_type='EV-POL-04' AND payload->>'noticeAction'='PUBLISH'
                """).update();
        assertThat(retry.execute()).isOne();
        when(time.now()).thenReturn(PROCESSED.plusMinutes(20).toInstant());
        assertThat(retry.execute()).isZero();
        assertThat(requests())
                .extracting(r -> r.payload().path("noticeAction").asString())
                .containsExactly("PUBLISH", "PUBLISH", "REPLACE", "REMOVE");
    }

    @Test
    @DisplayName("D-POL-20 정책 저장이 잠근 문서를 기다리지 않고 다른 버전을 재전송한 뒤 다음 회차에 복구한다")
    void lockedDocument() {
        NoticeOutbox.markSent(jdbc);
        transaction.executeWithoutResult(tx -> {
            jdbc.sql("SELECT version_id FROM document_version WHERE tenant_id IS NULL AND change_no=3 FOR UPDATE")
                    .query(String.class)
                    .single();
            var runs = ConcurrentCalls.twice(() -> transaction.execute(status -> {
                jdbc.sql("SET LOCAL lock_timeout = '1s'").update();
                return retry.execute();
            }));
            assertThat(runs).allSatisfy(r -> assertThat(r.error()).isNull());
            assertThat(requests())
                    .extracting(r -> r.payload().path("noticeAction").asString())
                    .containsExactly("PUBLISH", "PUBLISH", "REPLACE", "REMOVE");
        });
        assertThat(retry.execute()).isEqualTo(2);
        assertThat(requests()).hasSize(6);
    }

    private List<Request> requests() {
        return jdbc.sql("""
                SELECT event_id, occurred_at, payload FROM outbox_event
                WHERE event_type='EV-POL-04' AND topic='central.policy.notice-requested'
                  AND message_key='TERMS' AND tenant_id IS NULL AND schema_version=1
                ORDER BY (payload->>'changeNo')::bigint
                """)
                .query((rs, i) -> new Request(
                        rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(), (ObjectNode)
                                json.readTree(rs.getString(3))))
                .list();
    }

    private EventEnvelope reply(int index, String result) {
        ObjectNode payload = originals.get(index).payload().deepCopy();
        payload.retain("reservationId", "versionId", "changeNo", "noticeAction");
        payload.put("result", result).put("processedAt", PROCESSED.toString());
        return new EventEnvelope(UUID.randomUUID(), "EV-NTF-01", 1, PROCESSED, null, payload);
    }

    private int count(String tableAndFilter) {
        return jdbc.sql("SELECT count(*) FROM " + tableAndFilter)
                .query(Integer.class)
                .single();
    }
}
