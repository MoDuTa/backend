package com.moduta.notification.audience;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.application.audience.*;
import com.moduta.notification.application.notice.*;
import com.moduta.notification.application.notice.dto.PostNoticeCommand;
import com.moduta.notification.infra.event.consume.NoticeAudienceHandler;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-NTF-05 공지 게시·열람·삭제 P1, F-NTF-03 알림 저장 및 전송 */
@IntegrationTest
@SpringBootTest(properties = "moduta.notification.audience.synthetic-enabled=true")
class NoticeAudienceIntegrationTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2035-01-01T10:00:00.123456+09:00");
    private static final String TOPIC = "001.rental.notice-audience-replied";
    private static final String A = "0193d4e7-1da0-7fa4-a501-f4c7b1637201";
    private static final String B = "0193d4e7-1da0-7fa4-a501-f4c7b1637202";
    private static final String C = "0193d4e7-1da0-7fa4-a501-f4c7b1637203";

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {
        OffsetDateTime now = NOW;
        boolean fail;

        @Bean
        DatabaseTime databaseTime() {
            return () -> now.toInstant();
        }

        @EventListener
        void failBeforeCommit(AudienceRequest.CheckRequested event) {
            if (fail) throw new IllegalStateException("합성 저장 실패");
        }
    }

    @Autowired
    Fixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    PostNotice post;

    @Autowired
    RemoveNotice remove;

    @Autowired
    NoticeAudienceHandler handler;

    @Autowired
    ReceiveAudienceBatch receive;

    @Autowired
    RecoverNoticeAudience recover;

    @Autowired
    TransactionTemplate transaction;

    @BeforeEach
    void reset() {
        fixture.now = NOW;
        fixture.fail = false;
    }

    private String post(List<String> regions, List<String> roles, String... services) {
        return post.execute(PostNoticeCommand.builder()
                        .noticeType("IMPORTANT")
                        .title("점검")
                        .body("일시 중단")
                        .postedBy("poster")
                        .roles(roles)
                        .tenantIds(regions)
                        .sources(List.of(services))
                        .build())
                .getNoticeId();
    }

    private String notice() {
        return post(List.of("001"), List.of("CITIZEN"), "RENTAL");
    }

    private ObjectNode batch(String id, int no, int total, String... members) {
        var payload = json.createObjectNode()
                .put("noticeId", id)
                .put("sourceService", "RENTAL")
                .put("tenantId", "001")
                .put("scopeKey", "001:CITIZEN:RIDING")
                .put("role", "CITIZEN")
                .put("postedAt", NOW.toString())
                .put("batchNo", no)
                .put("batchTotal", total)
                .put("empty", members.length == 0);
        var ids = payload.putArray("accountIds");
        for (String member : members) ids.add(member);
        return payload;
    }

    private EventEnvelope envelope(String type, ObjectNode body) {
        return new EventEnvelope(
                numbers.nextUuid(),
                type,
                1,
                NOW,
                body.path("tenantId").isNull() ? null : body.path("tenantId").asString(),
                body);
    }

    private void reply(ObjectNode body) {
        handler.handle(envelope("EV-RNT-14", body), TOPIC, body.get("noticeId").asString());
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private void register(String account, String device, OffsetDateTime expires) {
        jdbc.sql(
                        "INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES (?,?,'ON','GRANTED',7)")
                .params(account, device)
                .update();
        jdbc.sql("""
            INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
            VALUES (?,?,?,?,?,decode('01','hex'),7)
            """)
                .params(device, account, "session-" + device, expires, "key-" + device)
                .update();
    }

    @Test
    @DisplayName("F-NTF-05 P1 NF-NTF-35 역순 회신과 누락 복구 후 겹친 회원의 최초 판정과 읽음을 보존한다")
    void missing() throws Exception {
        String id = notice();
        register(A, "기기", NOW.plusDays(2));
        reply(batch(id, 3, 3, A));
        jdbc.sql("INSERT INTO read_receipt SELECT notification_id,?,tenant_id,received_at FROM inbox_item")
                .param(A)
                .update();
        reply(batch(id, 1, 3, A, B));
        assertThat(count("inbox_item")).isEqualTo(2);
        recover.execute(id);
        recover.execute(id);
        var events = OutboxEvents.all(jdbc);
        assertThat(events).hasSize(2);
        var recovery = events.getLast();
        assertThat(recovery.tenantId()).isEqualTo("001");
        assertThat(recovery.messageKey()).isEqualTo(id);
        var expected = ((ObjectNode) events.getFirst().payload()).put("requestType", "RECOVERY");
        expected.putArray("missingBatchNos").add(2);
        assertThat(recovery.payload()).isEqualTo(expected);
        register(B, "later", NOW.plusDays(2));
        reply(batch(id, 2, 3, A, B, C));
        recover.execute(id);
        assertThat(count("outbox_event")).isEqualTo(2);
        for (var table : List.of("audience_batch", "audience_member", "send_request", "inbox_item", "delivery"))
            assertThat(count(table)).as(table).isEqualTo(3);
        assertThat(count("read_receipt")).isOne();
        assertThat(count("delivery WHERE status='PENDING'")).isOne();
        var key = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest("기기".getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.sql("""
            SELECT d.destination_key FROM delivery d JOIN send_request r USING(request_id) JOIN inbox_item i USING(request_id)
            WHERE r.source_service='NOTIFICATION' AND r.kind='NTF_IMPORTANT_NOTICE' AND r.priority='BULK'
            AND r.cause_id=r.notice_id AND r.notice_id=? AND r.target_type='APP' AND r.target_id=? AND r.target_id=d.recipient_id
            AND i.title='점검' AND i.body='일시 중단' AND i.received_at=d.next_attempt_at AND d.next_attempt_at=?
            AND d.channel='PUSH' AND d.session_id='session-기기' AND d.token_key='key-기기' AND d.registration_revision=7
            AND d.tenant_id='001' AND d.expires_at=r.expires_at AND r.expires_at=? AND d.status='PENDING'
            """)
                        .params(id, A, NOW, NOW.plusDays(1))
                        .query(String.class)
                        .single())
                .isEqualTo(key);
    }

    @Test
    @DisplayName("F-NTF-05 P1 NF-NTF-42 복구하면 완료한 A와 게시 당시 대상 밖 C를 제외하고 B만 추가한다")
    void onlyNewMember() {
        String id = post(List.of("001"), List.of("CITIZEN"), "RENTAL", "BILLING");
        register(A, "first", NOW.plusDays(2));
        register(B, "second", NOW.plusDays(2));
        reply(batch(id, 1, 2, A));
        jdbc.sql("UPDATE delivery SET status='ACCEPTED',next_attempt_at=NULL WHERE recipient_id=?")
                .param(A)
                .update();
        var billing = batch(id, 1, 1, A).put("sourceService", "BILLING").put("scopeKey", "001:CITIZEN:PASS_HOLDER");
        handler.handle(envelope("EV-BIL-04", billing), "central.billing.notice-audience-replied", id);
        register(C, "after", NOW.plusDays(2));
        recover.execute(id);
        assertThat(OutboxEvents.all(jdbc)).hasSize(3);
        assertThat(OutboxEvents.all(jdbc)
                        .getLast()
                        .payload()
                        .path("missingBatchNos")
                        .toString())
                .isEqualTo("[2]");
        reply(batch(id, 2, 2, A, B));
        assertThat(jdbc.sql("SELECT recipient_id||'/'||status FROM delivery")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(A + "/ACCEPTED", B + "/PENDING");
        assertThat(jdbc.sql("SELECT target_id FROM send_request JOIN inbox_item USING(request_id)")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(A, B);
    }

    @Test
    @DisplayName("F-NTF-03 E6 세션 번호가 비거나 다른 등록 순서가 있으면 푸시만 생략한다")
    void staleRegistration() {
        String id = notice();
        jdbc.sql(
                        "INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES (?,'missing','ON','GRANTED',7)")
                .param(A)
                .update();
        jdbc.sql("""
            INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
            VALUES ('missing',?,'',?,'key-missing',decode('01','hex'),7)
            """).params(A, NOW.plusDays(1)).update();
        register(B, "replaced", NOW.plusDays(1));
        jdbc.sql("UPDATE device_cursor SET revision=8 WHERE device_id='replaced'")
                .update();
        reply(batch(id, 1, 1, A, B));
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery WHERE status='PENDING'")).isZero();
        assertThat(jdbc.sql("SELECT reason FROM delivery_attempt")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("SESSION_INFO_MISSING", "REGISTRATION_REPLACED");
    }

    @Test
    @DisplayName("F-NTF-05 P1 첫 회신이 없으면 CHECK만 한 번, 0명은 명시적으로 완료한다")
    void empty() throws Exception {
        String id = notice();
        race(() -> recover.execute(id), () -> recover.execute(id));
        assertThat(OutboxEvents.all(jdbc)).hasSize(2);
        var check = OutboxEvents.all(jdbc).getLast().payload();
        assertThat(check.get("requestType").asString()).isEqualTo("CHECK");
        assertThat(check.get("missingBatchNos").size()).isZero();
        reply(batch(id, 0, 0));
        reply(batch(id, 0, 0));
        recover.execute(id);
        assertThat(count("audience_source WHERE batch_total=0 AND received_at IS NOT NULL"))
                .isOne();
        assertThat(count("audience_batch WHERE batch_no=0")).isOne();
        assertThat(count("send_request")).isZero();
        assertThat(count("outbox_event")).isEqualTo(2);
        assertThatThrownBy(() -> reply(batch(id, 1, 1, A))).isInstanceOf(UnreadableEventException.class);
    }

    private void race(Runnable one, Runnable two) throws Exception {
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> {
                gate.await();
                one.run();
                return true;
            });
            var b = pool.submit(() -> {
                gate.await();
                two.run();
                return true;
            });
            gate.countDown();
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-NTF-05 P1 여러 지역·제공처의 동시 회신, 이벤트 중복, 번호별 명단·전체 수 충돌")
    void concurrent() throws Exception {
        String id = post(List.of("001", "002"), List.of("CITIZEN"), "RENTAL", "BILLING");
        var first = envelope("EV-RNT-14", batch(id, 1, 1, A, B));
        var second = envelope(
                "EV-BIL-04",
                batch(id, 1, 1, A)
                        .put("tenantId", "002")
                        .put("sourceService", "BILLING")
                        .put("scopeKey", "002:CITIZEN:PASS_HOLDER"));
        race(
                () -> handler.handle(first, TOPIC, id),
                () -> handler.handle(second, "central.billing.notice-audience-replied", id));
        handler.handle(first, TOPIC, id);
        race(() -> reply(batch(id, 1, 1, B, A, A)), () -> reply(batch(id, 1, 1, A, B)));
        assertThatThrownBy(() -> reply(batch(id, 1, 1, C))).isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> reply(batch(id, 2, 2, C))).isInstanceOf(UnreadableEventException.class);
        assertThat(count("processed_event")).isEqualTo(4);
        assertThat(count("audience_batch")).isEqualTo(2);
        assertThat(count("audience_member")).isEqualTo(2);
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-NTF-05 P1 전국 Rental은 요청·회신·복구를 보류하고 전국 소속 기사는 중앙 Account로 처리한다")
    void national() {
        String id = post(List.of(), List.of("CITIZEN", "DRIVER"), "RENTAL");
        recover.execute(id);
        var driver = batch(id, 1, 1, A)
                .putNull("tenantId")
                .put("role", "DRIVER")
                .put("sourceService", "ACCOUNT")
                .put("scopeKey", "ALL:DRIVER:AFFILIATED");
        handler.handle(envelope("EV-ACC-15", driver), "central.account.notice-audience-replied", id);
        recover.execute(id);
        assertThat(count("audience_source")).isEqualTo(2);
        assertThat(OutboxEvents.all(jdbc)).hasSize(2).allSatisfy(e -> {
            assertThat(e.tenantId()).isNull();
            assertThat(e.payload().path("sourceService").asString()).isEqualTo("ACCOUNT");
        });
        assertThatThrownBy(() -> reply(batch(id, 1, 1, B).putNull("tenantId").put("scopeKey", "ALL:CITIZEN:RIDING")))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("inbox_item WHERE tenant_id IS NULL")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E1 요청 범위·봉투·키·시각·번호·0명 표시·자료형이 틀리면 대상 추정 없이 거절한다")
    void invalid() {
        String id = notice();
        for (var bad : List.of(
                batch(id, 0, 1, A),
                batch(id, 2, 1, A),
                batch(id, 1, 1),
                batch(id, 0, 0, A),
                batch(id, 1, 10001, A),
                batch(id, 1, 1, ""),
                batch(id, 1, 1, A).put("role", "DRIVER"),
                batch(id, 1, 1, A).put("empty", true),
                batch(id, 1, 1, A).put("postedAt", NOW.plusSeconds(1).toString()),
                batch(id, 1, 1, A).put("batchNo", "1"),
                batch(id, 1, 1, A).put("sourceService", "BILLING"),
                batch(id, 1, 1, A).put("scopeKey", "002:CITIZEN:RIDING"),
                batch(id, 1, 1, A).put("sourceService", "BILLING").put("scopeKey", "001:CITIZEN:PASS_HOLDER"))) {
            assertThatThrownBy(() -> reply(bad)).isInstanceOf(UnreadableEventException.class);
        }
        var valid = envelope("EV-RNT-14", batch(id, 1, 1, A));
        assertThatThrownBy(() -> handler.handle(valid, TOPIC, B)).isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> handler.handle(valid, "002.rental.notice-audience-replied", id))
                .isInstanceOf(UnreadableEventException.class);
        var mismatched = new EventEnvelope(
                numbers.nextUuid(),
                "EV-RNT-14",
                1,
                NOW,
                "001",
                batch(id, 1, 1, A).put("tenantId", "002").put("scopeKey", "002:CITIZEN:RIDING"));
        assertThatThrownBy(() -> handler.handle(mismatched, TOPIC, id)).isInstanceOf(UnreadableEventException.class);
        var unsolicited = envelope(
                "EV-BIL-04",
                batch(id, 1, 1, A).put("sourceService", "BILLING").put("scopeKey", "001:CITIZEN:PASS_HOLDER"));
        assertThatThrownBy(() -> handler.handle(unsolicited, "central.billing.notice-audience-replied", id))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("processed_event")).isZero();
        assertThat(count("audience_batch")).isZero();
        assertThat(count("send_request")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 E2 저장 실패 시 처리 표식과 묶음·전달까지 되돌리고 같은 이벤트로 복구한다")
    void rollback() {
        String id = notice();
        register(A, "a", NOW.plusDays(1));
        var event = envelope("EV-RNT-14", batch(id, 1, 2, A, B));
        fixture.fail = true;
        assertThatThrownBy(() -> handler.handle(event, TOPIC, id))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("합성 저장 실패");
        fixture.fail = false;
        for (var table : List.of(
                "processed_event",
                "audience_batch",
                "audience_member",
                "send_request",
                "inbox_item",
                "delivery",
                "delivery_attempt")) assertThat(count(table)).as(table).isZero();
        assertThat(count("audience_source WHERE batch_total IS NULL")).isOne();
        handler.handle(event, TOPIC + ".notification-central.retry-1000", id);
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery WHERE status='PENDING'")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E5 발송 기한 직전만 저장하고 기한부터 복구 요청도 중단한다")
    void expires() {
        var id = notice();
        fixture.now = NOW.plusDays(1).minusNanos(1000);
        reply(batch(id, 1, 3, A));
        fixture.now = NOW.plusDays(1);
        reply(batch(id, 2, 3, B));
        recover.execute(id);
        fixture.now = fixture.now.plusSeconds(1);
        reply(batch(id, 3, 3, C));
        assertThat(count("inbox_item")).isOne();
        assertThat(count("audience_batch")).isOne();
        assertThat(count("outbox_event")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E6 종료·만료·탈퇴·수신 해제·OS 차단 기기는 알림함을 유지하고 전송하지 않는다")
    void skipped() {
        String id = notice();
        register(A, "expired", NOW);
        register(A, "ended", NOW.plusDays(2));
        register(B, "blocked", NOW.plusDays(2));
        jdbc.sql("INSERT INTO session_block(account_id,session_id,ended_at) VALUES (?,'session-ended',?)")
                .params(A, NOW)
                .update();
        jdbc.sql("INSERT INTO account_block(account_id,withdrawn_at) VALUES (?,?)")
                .params(B, NOW)
                .update();
        jdbc.sql("""
            INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision)
            VALUES (?,'off','OFF','GRANTED',1),(?,'denied','OFF','DENIED',1)
            """).params(A, A).update();
        reply(batch(id, 1, 1, A, B, C));
        assertThat(count("inbox_item")).isEqualTo(3);
        assertThat(count("delivery WHERE status='SKIPPED' AND next_attempt_at IS NULL"))
                .isEqualTo(6);
        assertThat(jdbc.sql("SELECT reason FROM delivery_attempt WHERE result='SKIPPED'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(
                        "SESSION_ENDED",
                        "SESSION_EXPIRED",
                        "WITHDRAWN",
                        "CHOICE_OFF",
                        "OS_PERMISSION_DENIED",
                        "NOT_REGISTERED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-NTF-05 A2·P1 NF-NTF-17 공지 삭제와 회신이 각각 먼저 잠그면 기존 저장만 보존하고 대기를 중단한다")
    void deleteRace(boolean removeFirst) throws Exception {
        String id = notice();
        register(A, "device", NOW.plusDays(2));
        Runnable deletion = () -> remove.execute(id, "operator");
        Runnable arrival = () -> receive.execute(AudienceBatch.read(batch(id, 1, 2, A), "001"));
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> transaction.executeWithoutResult(status -> {
                (removeFirst ? deletion : arrival).run();
                locked.countDown();
                try {
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(removeFirst ? arrival : deletion);
            try {
                assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        reply(batch(id, 2, 2, B));
        recover.execute(id);
        assertThat(count("notice WHERE status='REMOVED'")).isOne();
        assertThat(count("inbox_item")).isEqualTo(removeFirst ? 0 : 1);
        assertThat(count("audience_member")).isEqualTo(removeFirst ? 0 : 1);
        assertThat(count("delivery WHERE status='PENDING'")).isZero();
        assertThat(count("delivery_attempt WHERE reason='NOTICE_REMOVED'")).isEqualTo(removeFirst ? 0 : 1);
        assertThat(count("outbox_event")).isOne();
    }
}
