package com.moduta.notification.intake;

import static org.assertj.core.api.Assertions.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.notification.application.inbox.CheckInbox;
import com.moduta.notification.application.inbox.dto.InboxCommand;
import com.moduta.notification.application.inbox.dto.InboxResult;
import com.moduta.notification.application.intake.ReceiveAlert;
import com.moduta.notification.application.ops.DispatchRootAlerts;
import com.moduta.notification.application.popup.ManageWebConnection;
import com.moduta.notification.application.popup.dto.WebConnectionCommand;
import com.moduta.notification.application.port.RootAlertChannel;
import com.moduta.notification.application.port.RootAlertChannel.Outcome;
import com.moduta.notification.application.port.RootAlertChannel.Result;
import com.moduta.notification.application.preference.ManageWebPreference;
import com.moduta.notification.application.preference.dto.WebPreferenceCommand;
import com.moduta.notification.config.intake.IntakeTopics;
import com.moduta.notification.infra.event.consume.intake.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-NTF-03 알림 저장 및 전송, F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 실제 수신 처리기와 격리 PostgreSQL을 사용한다. */
@IntegrationTest
@SpringBootTest
class IntakeIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        TestTime databaseTime(JdbcClient db) {
            return new TestTime(db);
        }
    }

    static class TestTime implements DatabaseTime {
        private final JdbcClient db;
        private Instant fixed;
        private Runnable onRead = () -> {};

        TestTime(JdbcClient db) {
            this.db = db;
        }

        @Override
        public Instant now() {
            onRead.run();
            return fixed == null
                    ? db.sql("select clock_timestamp()")
                            .query(OffsetDateTime.class)
                            .single()
                            .toInstant()
                    : fixed;
        }
    }

    @Autowired
    TestTime time;

    @AfterEach
    void reset() {
        time.fixed = null;
        time.onRead = () -> {};
    }

    @Autowired
    AlertHandler alerts;

    @Autowired
    CheckInbox inbox;

    @Autowired
    AccountCleanupHandler cleanup;

    @Autowired
    JdbcClient db;

    @Autowired
    JsonMapper json;

    @Autowired
    Flyway flyway;

    private final OffsetDateTime at =
            OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS).minusSeconds(5);
    private static final String RENT = "001.rental.notification-requested";
    private static final String BILL = "central.billing.alert-requested";
    private static final String STATUS = "central.account.billing-operator-status-changed";
    private static final String SECURITY = "central.account.account-security-changed";
    private static final String STATION = "001.station.beacon-inspection-received";

    private EventEnvelope event(String type, String tenant, ObjectNode payload) {
        return new EventEnvelope(UUID.randomUUID(), type, 1, at, tenant, payload);
    }

    private ObjectNode request(String kind, String cause, String priority, String params) {
        var p = json.createObjectNode()
                .put("alertType", kind)
                .put("occurredAt", at.toString())
                .put("causeId", cause)
                .put("businessId", cause)
                .put("priority", priority)
                .put("validUntil", at.plusHours(24).toString());
        p.set("params", json.readTree(params));
        return p;
    }

    private ObjectNode security(String action) {
        return request("ACCOUNT_SECURITY", action, "NORMAL", "{}")
                .put("targetUserId", "a")
                .set("params", json.createObjectNode().put("action", action));
    }

    private EventEnvelope returned(String tenant) {
        var p = request("RETURN_DONE", "ride:RETURN_DONE:1", "URGENT", "{}")
                .put("targetUserId", "a")
                .put("businessId", "ride")
                .put("validUntil", at.plusHours(1).toString());
        p.putObject("params")
                .put("returnStationId", "station")
                .put("endedAt", at.toString())
                .putNull("feeAmount")
                .put("lockReceivedAt", at.minusSeconds(1).toString())
                .put("unknown", "discard");
        return event("EV-RNT-07", tenant, p);
    }

    private void register(String owner, String device, String session, long revision) {
        db.sql(
                        "INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES (?,?,'ON','GRANTED',?)")
                .params(owner, device, revision)
                .update();
        db.sql("""
            INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
            VALUES (?,?,?,clock_timestamp()+interval '1 day',?,'x',?)
            """).params(device, owner, session, "key-" + device, revision).update();
    }

    private int count(String table) {
        return db.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private String value(String sql) {
        return db.sql(sql).query(String.class).single();
    }

    private void together(Runnable first, Runnable second) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                first.run();
                return true;
            });
            var b = pool.submit(() -> {
                start.await();
                second.run();
                return true;
            });
            start.countDown();
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        }
    }

    @Test
    @DisplayName("F-NTF-03·04 일반 요청과 계정 정리 토픽을 분리하고 공통 재시도와 두 배포 지역을 등록한다")
    void subscriptions(@Autowired KafkaListenerEndpointRegistry registry, @Autowired IntakeTopics topics) {
        var subscriptions = registry.getListenerContainers().stream()
                .map(c -> c.getContainerProperties().getTopics())
                .filter(Objects::nonNull)
                .map(Arrays::asList)
                .toList();
        var alerts = Arrays.asList(topics.alerts());
        assertThat(alerts)
                .contains(RENT, "002.rental.notification-requested")
                .doesNotContain(
                        IntakeTopics.SESSION,
                        IntakeTopics.WITHDRAWAL,
                        "central.account.withdrawal-confirmed-region-001",
                        "central.policy.notice-requested",
                        "003.rental.notification-requested");
        var cleanup = List.of("central.account.session-ended", "central.account.withdrawal-confirmed");
        for (var expected : List.of(alerts, cleanup)) {
            assertSingleSubscription(subscriptions, expected);
            assertSingleSubscription(
                    subscriptions,
                    expected.stream()
                            .map(topic -> topic + ".notification-central.retry-1000")
                            .toList());
        }
    }

    private static void assertSingleSubscription(List<List<String>> subscriptions, List<String> expected) {
        // 전용 리스너가 추가돼도 이 목록의 토픽은 한 컨테이너에서만 함께 구독해야 한다.
        assertThat(subscriptions)
                .filteredOn(actual -> !Collections.disjoint(actual, expected))
                .singleElement()
                .satisfies(actual -> assertThat(actual).containsExactlyInAnyOrderElementsOf(expected));
    }

    @Test
    @DisplayName("F-NTF-03 R-NTF-03 동시 중복과 복구 뒤에도 수신 시각·기한·최초 기기와 잠금 시각이 고정된다")
    void duplicates() throws Exception {
        register("a", "기기", "s1", 1);
        var e = returned("001");
        together(() -> alerts.handle(e, RENT), () -> alerts.handle(returned("001"), RENT));
        alerts.handle(e, RENT);
        String receipt = value("select received_at from inbox_item");
        register("a", "late", "s2", 1);
        var replay = returned("001");
        ((ObjectNode) replay.payload()).put("validUntil", at.plusDays(1).toString());
        alerts.handle(replay, RENT + ".notification-central.retry-5000");
        assertThat(count("processed_event")).isEqualTo(3);
        assertThat(count("send_request")).isOne();
        assertThat(value("select received_at from inbox_item")).isEqualTo(receipt);
        assertThat(value("select payload->>'lockReceivedAt' from send_request"))
                .isEqualTo(at.minusSeconds(1).toString());
        assertThat(value("select payload::text from send_request")).doesNotContain("unknown");
        assertThat(value("select body from inbox_item")).contains("요금 확인 중").doesNotContain("0원");
        assertThat(count("delivery")).isOne();
        assertThat(count("""
          delivery d join send_request r using(request_id) join inbox_item i using(request_id)
          where channel='PUSH' and recipient_id='a' and session_id='s1' and registration_revision=1 and token_key='key-기기'
            and destination_key=encode(sha256(convert_to('기기','UTF8')),'hex')
            and status='PENDING' and next_attempt_at=i.received_at and d.expires_at=r.requested_at+interval '1 hour'
          """)).isOne();
        alerts.handle(returned("002"), "002.rental.notification-requested");
        assertThat(count("inbox_item")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-NTF-03 E1 잘못된 발신자·지역·필수값·보안 정보·알림 종류는 저장하지 않는다")
    void rejects() {
        var bad = security("PASSWORD_RESET");
        bad.withObject("/params").put("phone", "synthetic");
        for (Runnable task : List.<Runnable>of(
                () -> alerts.handle(returned("002"), RENT),
                () -> alerts.handle(returned("001"), BILL),
                () -> alerts.handle(event("EV-BIL-03", "001", security("PASSWORD_RESET")), BILL),
                () -> alerts.handle(event("EV-ACC-11", null, bad), SECURITY),
                () -> alerts.handle(event("EV-ACC-11", "001", security("PASSWORD_RESET")), SECURITY),
                () -> alerts.handle(event("EV-ACC-11", null, security("UNKNOWN")), SECURITY),
                () -> alerts.handle(
                        event("EV-ACC-11", null, security("PASSWORD_RESET").putNull("targetUserId")), SECURITY),
                () -> alerts.handle(
                        event("EV-ACC-11", null, security("PASSWORD_RESET").putNull("validUntil")), SECURITY),
                () -> alerts.handle(
                        event("EV-ACC-11", null, security("PASSWORD_RESET").putNull("causeId")), SECURITY))) {
            assertThatThrownBy(task::run).isInstanceOf(UnreadableEventException.class);
        }
        assertThat(count("processed_event")).isZero();
        assertThat(count("send_request")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 E2 알림함 저장 실패는 발송 요청·전달·중복 기록까지 되돌리고 같은 이벤트를 복구한다")
    void rollback() {
        register("a", "d", "s", 1);
        var e = returned("001");
        JdbcClient owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        owner.sql("ALTER TABLE inbox_item ADD CONSTRAINT intake_failure CHECK (false) NOT VALID")
                .update();
        try {
            assertThatThrownBy(() -> alerts.handle(e, RENT)).isInstanceOf(DataAccessException.class);
            assertThat(count("processed_event")).isZero();
            assertThat(count("delivery")).isZero();
            assertThat(count("send_request")).isZero();
        } finally {
            owner.sql("ALTER TABLE inbox_item DROP CONSTRAINT intake_failure").update();
        }
        alerts.handle(e, RENT);
        assertThat(count("delivery")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E5 반납 예정 시각에 도달한 대여 확정은 복구해도 새로 저장하지 않는다")
    void expired() {
        var due = at.plusMinutes(15);
        time.fixed = due.toInstant();
        var p = request("LATE_CONFIRMED", "late", "URGENT", "{}")
                .put("targetUserId", "a")
                .put("validUntil", due.toString());
        p.putObject("params")
                .put("bikeNo", "bike")
                .put("startedAt", at.minusHours(1).toString())
                .put("dueAt", due.toString());
        alerts.handle(event("EV-RNT-07", "001", p), RENT);
        assertThat(count("send_request")).isZero();
        assertThat(count("delivery")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"PHONE_DETACHED,0", "MIGRATION_LINKED,0", "SOCIAL_UNLINKED,1", "ACCOUNT_RECOVERED,1"})
    @DisplayName("F-NTF-03 D-NTF-51 보안 변경 종류만 저장하며 과거 번호 분리·이관 연결은 알림함만 사용한다")
    void securityChoice(String action, int pushes) {
        register("a", "d", "s", 1);
        alerts.handle(event("EV-ACC-11", null, security(action)), SECURITY);
        assertThat(value("select payload->>'action' from send_request")).isEqualTo(action);
        assertThat(count("delivery")).isEqualTo(pushes);
    }

    private EventEnvelope end(String session) {
        return event(
                "EV-ACC-02",
                null,
                json.createObjectNode()
                        .put("accountId", "a")
                        .put("sessionId", session)
                        .put("roleCode", "CITIZEN")
                        .put("endedAt", at.toString())
                        .put("reason", "LOGOUT"));
    }

    private EventEnvelope withdrawal() {
        return event(
                "EV-ACC-04",
                null,
                json.createObjectNode()
                        .put("userId", "a")
                        .put("confirmedAt", at.toString())
                        .put("withdrawalRequestId", "w"));
    }

    @Test
    @DisplayName("F-NTF-04 E1 대상·세션·탈퇴 번호 누락 및 지역용 토픽은 차단이나 삭제 없이 실패한다")
    void incomplete() {
        register("a", "d", "s", 1);
        var empty = end("s");
        ((ObjectNode) empty.payload()).remove("accountId");
        var noRequest = withdrawal();
        ((ObjectNode) noRequest.payload()).remove("withdrawalRequestId");
        for (var e : List.of(end(""), empty))
            assertThatThrownBy(() -> cleanup.handle(e, IntakeTopics.SESSION))
                    .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> cleanup.handle(noRequest, IntakeTopics.WITHDRAWAL))
                .isInstanceOf(UnreadableEventException.class);
        assertThatThrownBy(() -> cleanup.handle(withdrawal(), IntakeTopics.WITHDRAWAL + "-region-001"))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("account_block") + count("session_block") + count("processed_event"))
                .isZero();
        assertThat(count("push_registration")).isOne();
    }

    @Test
    @DisplayName("F-NTF-04 E2 D-NTF-53 삭제 실패 후 차단은 커밋되고 F-NTF-03 E6은 알림함만 남기며 재시도 때 다른 세션을 보존한다")
    void cleanupFailure() {
        register("a", "d", "old", 1);
        register("a", "other", "new", 1);
        var e = end("old");
        JdbcClient owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        owner.sql("ALTER TABLE device_cursor ADD CONSTRAINT intake_failure CHECK (NOT is_revoked)")
                .update();
        try {
            assertThatThrownBy(() -> cleanup.handle(e, IntakeTopics.SESSION)).isInstanceOf(DataAccessException.class);
            assertThat(count("session_block")).isOne();
            assertThat(count("processed_event")).isZero();
            assertThat(count("push_registration")).isEqualTo(2);
            alerts.handle(returned("001"), RENT);
            assertThat(value("select reason from delivery_attempt")).isEqualTo("SESSION_ENDED");
            assertThat(value("select session_id from delivery where status='PENDING'"))
                    .isEqualTo("new");
        } finally {
            owner.sql("ALTER TABLE device_cursor DROP CONSTRAINT intake_failure")
                    .update();
        }
        cleanup.handle(e, IntakeTopics.SESSION + ".notification-central.retry-1000");
        cleanup.handle(e, IntakeTopics.SESSION);
        assertThat(value("select session_id from push_registration")).isEqualTo("new");
        assertThat(count("processed_event")).isEqualTo(2);
        assertThat(count("app_preference")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-NTF-04 세션 종료가 늦게 와도 바뀐 기기 소유자를 지키고 탈퇴 중복은 해당 시민의 모든 등록만 삭제한다")
    void replacement() throws Exception {
        register("b", "shared", "new", 2);
        register("a", "one", "one", 1);
        register("a", "two", "two", 1);
        cleanup.handle(end("old"), IntakeTopics.SESSION);
        assertThat(count("push_registration")).isEqualTo(3);
        var w = withdrawal();
        together(() -> cleanup.handle(w, IntakeTopics.WITHDRAWAL), () -> cleanup.handle(w, IntakeTopics.WITHDRAWAL));
        assertThat(value("select account_id from push_registration")).isEqualTo("b");
        assertThat(count("account_block")).isOne();
        assertThat(count("processed_event")).isEqualTo(2);
        alerts.handle(event("EV-ACC-11", null, security("SOCIAL_LINKED")), SECURITY);
        assertThat(count("send_request")).isZero();
        assertThatThrownBy(() -> register("a", "late", "s", 1)).isInstanceOf(DataAccessException.class);
    }

    private void connect(String id, String role, String tenant, Long version) {
        db.sql("""
            INSERT INTO web_connection(connection_id,session_id,account_id,role_code,tenant_id,login_state_version,last_seen_at,expires_at)
            VALUES (?,?,?,?,?,?,clock_timestamp(),clock_timestamp()+interval '1 hour')
            """).params(id, "session-" + id, id, role, tenant, version).update();
    }

    private EventEnvelope inspection(String cause, boolean open, OffsetDateTime received) {
        var p = request("STN_BEACON_INSPECTION_RECEIVED", cause, "NORMAL", "{}")
                .put("targetTenantId", "001")
                .put("targetPermission", "F-STN-04")
                .put("occurredAt", received.toString())
                .put("validUntil", received.plusHours(24).toString());
        p.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL");
        p.putObject("params").put("stationId", "station").put("hadOpenInspection", open);
        return new EventEnvelope(UUID.randomUUID(), "EV-STN-02", 1, received, "001", p);
    }

    @Test
    @DisplayName("F-NTF-03 비콘 점검은 두 역할에 저장하고 최초 관할 접속의 10분 미만 팝업만 예약한다")
    void inspection() {
        connect("one", "TENANT_MASTER", "001", null);
        connect("two", "TENANT_MASTER", "002", null);
        connect("off", "TENANT_GENERAL", "001", null);
        db.sql("INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('off',false)")
                .update();
        alerts.handle(inspection("c1", false, at), STATION);
        connect("late", "TENANT_GENERAL", "001", null);
        alerts.handle(inspection("c1", false, at), STATION);
        alerts.handle(inspection("c2", true, at), STATION);
        alerts.handle(inspection("c3", false, at.minusMinutes(10)), STATION);
        assertThat(count("inbox_item")).isEqualTo(6);
        assertThat(value("select connection_id from delivery where status='PENDING'"))
                .isEqualTo("one");
        assertThat(
                        count(
                                "delivery d join send_request r using(request_id) where d.expires_at=r.occurred_at+interval '10 minutes' and d.status='PENDING'"))
                .isOne();
        assertThat(count("delivery_attempt where reason='POPUP_OFF'")).isEqualTo(2);
        assertThat(count("delivery_attempt where reason='EXPIRED'")).isEqualTo(2);
        assertThat(count("delivery where recipient_id='two'")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 E1 관할이 다르거나 역할을 덧붙인 요청은 일부도 저장하지 않는다")
    void forgedRole() {
        var e = inspection("c1", false, at);
        var p = (ObjectNode) e.payload();
        p.put("targetTenantId", "002");
        assertThatThrownBy(() -> alerts.handle(e, STATION)).isInstanceOf(UnreadableEventException.class);
        p.put("targetTenantId", "001")
                .putArray("targetRoles")
                .add("CENTRAL_MASTER")
                .add("TENANT_MASTER");
        assertThatThrownBy(() -> alerts.handle(e, STATION)).isInstanceOf(UnreadableEventException.class);
        assertThat(count("send_request")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 EV-RPT-03 중앙 집계에는 신고 상세 번호·접수 시각·팝업을 남기지 않는다")
    void summary() {
        var p = request("RPT_THEFT_HOLD_REALERT", "report", "NORMAL", "{}").put("targetTenantId", "001");
        p.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL").add("CENTRAL_MASTER");
        p.putObject("params")
                .put("realertScope", "TENANT_AND_CENTRAL")
                .put("receivedAt", at.minusDays(2).toString());
        connect("central", "CENTRAL_MASTER", null, null);
        alerts.handle(event("EV-RPT-03", "001", p), "001.report.theft-hold-realert-requested");
        assertThat(count("inbox_item")).isEqualTo(3);
        assertThat(
                        count(
                                "send_request where target_id='CENTRAL_MASTER' and business_ref is null and payload->>'receivedAt' is null"))
                .isOne();
        assertThat(count("delivery")).isZero();
    }

    private void field(String driver, long seq, String action) {
        var p = request("FOP_MANUAL_REASSIGNED", "task:" + seq, "NORMAL", "{}")
                .put("businessId", "task")
                .put("targetUserId", driver)
                .put("targetTenantId", "001");
        p.putObject("params")
                .put("taskId", "task")
                .put("assignSeq", seq)
                .put("changeType", action)
                .put("cause", "ADMIN")
                .put("planVersion", 1);
        alerts.handle(event("EV-FOP-03", "001", p), "001.field-ops.work-alert-requested");
    }

    @Test
    @DisplayName("F-NTF-03 EV-FOP-03 B→C가 먼저 와도 늦은 A 해제만 보존하고 B 과거 배정을 버린다")
    void driverOrder() {
        field("b", 2, "RELEASE");
        field("c", 2, "ASSIGN");
        field("b", 1, "ASSIGN");
        field("a", 1, "RELEASE");
        field("a", 1, "RELEASE");
        assertThat(count("field_assignment")).isEqualTo(3);
        assertThat(count("inbox_item")).isEqualTo(3);
        assertThat(value("select action from field_assignment where driver_id='b'"))
                .isEqualTo("RELEASE");
    }

    private void status(long v, String state) {
        alerts.handle(
                event(
                        "EV-ACC-08",
                        null,
                        json.createObjectNode()
                                .put("accountId", "op")
                                .put("status", state)
                                .put("changedAt", at.toString())
                                .put("stateVersion", v)),
                STATUS);
    }

    private ObjectNode assignment(long seq, long version, String action) {
        var p = request(action == null ? "BIL_DIFF_REFUND_UNCONFIRMED" : "BIL_MANUAL_CHECK", "case", "NORMAL", "{}")
                .put("target", "BILLING_OPERATOR")
                .put("targetTenantId", "001")
                .put("assignSeq", seq);
        p.putArray("targetRoles").add("BILLING_OPERATOR");
        var params = p.putObject("params").put("caseType", "DIFF_REFUND_FAILED");
        if (action == null) params.put("refundReasonId", "refund");
        else p.put("assignAction", action);
        if ("RELEASED".equals(action) || "REASSIGNED".equals(action)) p.put("previousAssigneeId", "op");
        if (!"RELEASED".equals(action)) p.put("assigneeId", "op").put("assigneeVersion", version);
        else p.remove("validUntil");
        return p;
    }

    private void bill(ObjectNode p) {
        alerts.handle(event("EV-BIL-03", "001", p), BILL);
    }

    @Test
    @DisplayName("F-NTF-03 NF-NTF-51 지정 계정 배정과 미확정 안내는 각각 한 번이고 재개 후 낮은 버전은 복원되지 않는다")
    void operatorOrder() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        connect("another", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        for (int i = 0; i < 2; i++) {
            bill(assignment(3, 7, "ASSIGNED"));
            bill(assignment(3, 7, null));
        }
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery where recipient_id='op' and login_state_version=7 and status='PENDING'"))
                .isEqualTo(2);
        assertThat(count("delivery where recipient_id='another'")).isZero();
        status(9, "ACTIVE");
        status(8, "STOPPED");
        assertThat(count("delivery_attempt where reason='VERSION_MISMATCH'")).isEqualTo(2);
        assertThat(value("select status from billing_operator")).isEqualTo("ACTIVE");
        bill(assignment(4, 7, "RELEASED"));
        bill(assignment(3, 7, "ASSIGNED"));
        bill(assignment(3, 7, null));
        assertThat(count("inbox_item where mark_reason='RELEASED'")).isEqualTo(2);
        bill(assignment(5, 9, "ASSIGNED"));
        bill(assignment(4, 7, "RELEASED"));
        assertThat(value("select assignment_no from billing_assignment")).isEqualTo("5");
        assertThat(count("inbox_item")).isEqualTo(3);
        assertThat(count("delivery where status='PENDING'")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 E1 담당자 없는 배정은 같은 차수로 보완하고 버전 모순은 즉시 팝업을 중단한다")
    void operatorConflict() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        bill(assignment(1, 7, "ASSIGNED").putNull("assigneeVersion"));
        assertThat(count("billing_assignment where is_pending")).isOne();
        assertThat(count("send_request")).isZero();
        bill(assignment(1, 7, "ASSIGNED"));
        assertThat(count("delivery where status='PENDING'")).isOne();
        status(7, "STOPPED");
        assertThat(count("billing_operator where is_conflicted")).isOne();
        assertThat(count("delivery where status='SKIPPED'")).isOne();
        bill(assignment(2, 7, "ASSIGNED"));
        assertThat(count("inbox_item")).isOne();
    }

    private enum PopupChange {
        OFF("POPUP_OFF", "web_preference where account_id='op' and not is_popup_enabled"),
        STOP("VERSION_MISMATCH", "billing_operator where status='STOPPED' and state_version=8"),
        VERSION("VERSION_MISMATCH", "billing_operator where status='ACTIVE' and state_version=9"),
        CONFLICT("VERSION_MISMATCH", "billing_operator where status='ACTIVE' and state_version=7 and is_conflicted"),
        RELEASE("ASSIGNMENT_CHANGED", "billing_assignment where assignment_no=4 and operator_id is null"),
        REASSIGN("ASSIGNMENT_CHANGED", "billing_assignment where assignment_no=4 and operator_id='other'");

        final String reason;
        final String changed;

        PopupChange(String reason, String changed) {
            this.reason = reason;
            this.changed = changed;
        }
    }

    private void changePopup(PopupChange change, ReceiveAlert receive) {
        switch (change) {
            // 접속을 미리 잠그지 않고 trg_pref가 전달 행을 직접 기다리게 한다.
            case OFF -> db.sql("""
                INSERT INTO web_preference(account_id,is_popup_enabled) VALUES ('op',false)
                ON CONFLICT (account_id) DO UPDATE SET is_popup_enabled=false
                """).update();
            case STOP, VERSION, CONFLICT ->
                receive.execute(
                        "ACCOUNT",
                        "EV-ACC-08",
                        null,
                        at,
                        json.createObjectNode()
                                .put("accountId", "op")
                                .put("changedAt", at.toString())
                                .put("status", change == PopupChange.VERSION ? "ACTIVE" : "STOPPED")
                                .put(
                                        "stateVersion",
                                        change == PopupChange.VERSION ? 9 : change == PopupChange.STOP ? 8 : 7));
            case RELEASE -> receive.execute("BILLING", "EV-BIL-03", "001", at, assignment(4, 7, "RELEASED"));
            case REASSIGN ->
                receive.execute(
                        "BILLING",
                        "EV-BIL-03",
                        "001",
                        at,
                        assignment(4, 7, "REASSIGNED").put("assigneeId", "other"));
        }
    }

    // 팝업 일시 실패를 쓰는 경로는 아직 없다. 대기 건을 선점한 경우에만 실패를 기록한다.
    private int failPopup() {
        return db.sql("""
            WITH failed AS (
                UPDATE delivery SET status='TEMP_FAILED',next_attempt_at=now()+interval '1 minute'
                WHERE channel='POPUP' AND recipient_id='op' AND status='PENDING' RETURNING delivery_id,tenant_id
            )
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            SELECT delivery_id,1,tenant_id,now(),now(),'TEMP_FAILED','TIMEOUT' FROM failed
            """).update();
    }

    @ParameterizedTest
    @EnumSource(PopupChange.class)
    @DisplayName("F-NTF-03 4단계·E3 일시 실패 커밋을 기다린 변경은 실패 이력 다음에 생략 사유를 한 번 남긴다")
    void failureBeforeSkip(
            PopupChange change,
            @Autowired ReceiveAlert receive,
            @Autowired TransactionTemplate tx,
            @Autowired ManageWebConnection connections)
            throws Exception {
        preparePopup();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = tx.execute(state -> {
                assertThat(failPopup()).isOne();
                var future = pool.submit(() -> changePopup(change, receive));
                awaitPopupLock(future);
                return future;
            });
            Objects.requireNonNull(waiting).get(10, TimeUnit.SECONDS);
        }
        assertThat(
                        count(
                                "delivery_attempt where attempt_no=1 and result='TEMP_FAILED' and reason='TIMEOUT' and tenant_id='001'"))
                .isOne();
        assertSkipped(change, 2, receive, connections);
    }

    @ParameterizedTest
    @EnumSource(PopupChange.class)
    @DisplayName("F-NTF-03 E3 API-NTF-10 먼저 생략한 팝업은 동시 조회와 뒤늦은 일시 실패가 가져가지 못한다")
    void skipBeforeFailure(
            PopupChange change,
            @Autowired ReceiveAlert receive,
            @Autowired TransactionTemplate tx,
            @Autowired ManageWebConnection connections)
            throws Exception {
        preparePopup();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var waiting = tx.execute(state -> {
                changePopup(change, receive);
                var future = pool.submit(this::failPopup);
                awaitPopupLock(future);
                CompletableFuture.runAsync(() -> assertNoPopup(connections), pool)
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();
                return future;
            });
            assertThat(Objects.requireNonNull(waiting).get(10, TimeUnit.SECONDS))
                    .isZero();
        }
        assertSkipped(change, 1, receive, connections);
    }

    private void preparePopup() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        bill(assignment(3, 7, "ASSIGNED"));
        assertThat(count("delivery where status='PENDING' and channel='POPUP'")).isOne();
    }

    private void awaitPopupLock(Future<?> future) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!db.sql("SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid()=ANY(pg_blocking_pids(pid)))")
                .query(Boolean.class)
                .single()) {
            if (future.isDone() || System.nanoTime() > limit) throw new AssertionError("팝업 전달 행 잠금 대기 없음");
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private void assertNoPopup(ManageWebConnection connections) {
        assertThat(connections
                        .execute(WebConnectionCommand.builder()
                                .accountId("op")
                                .role(UserRole.BILLING_OPERATOR)
                                .sessionId("session-op")
                                .connectionId("op")
                                .loginStateVersion(7L)
                                .build())
                        .getPopups())
                .isEmpty();
    }

    private void assertSkipped(PopupChange change, int attempt, ReceiveAlert receive, ManageWebConnection connections) {
        assertThat(count(change.changed)).isOne();
        assertThat(count("delivery where status='SKIPPED' and next_attempt_at is null"))
                .isOne();
        assertThat(db.sql("""
            SELECT reason FROM delivery_attempt WHERE tenant_id='001' AND attempt_no=? AND result='SKIPPED'
            """).param(attempt).query(String.class).single()).isEqualTo(change.reason);
        changePopup(change, receive);
        assertNoPopup(connections);
        assertThat(count("delivery_attempt")).isEqualTo(attempt);
    }

    @Test
    @DisplayName("F-NTF-03 배정 전 환불 안내는 재처리하고 재배정은 이전 담당자 팝업·상세를 막는다")
    void reassign() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        var e = event("EV-BIL-03", "001", assignment(1, 7, null));
        assertThatThrownBy(() -> alerts.handle(e, BILL)).isInstanceOf(IllegalStateException.class);
        bill(assignment(1, 7, "ASSIGNED"));
        alerts.handle(e, BILL);
        bill(assignment(2, 7, "REASSIGNED").put("assigneeId", "next"));
        assertThat(count("inbox_item where mark_reason='REASSIGNED'")).isEqualTo(2);
        assertThat(count("delivery_attempt where reason='ASSIGNMENT_CHANGED'")).isEqualTo(2);
        assertThat(count("send_request where target_id='next'")).isOne();
    }

    private static final String TENANT_OPS = "central.tenant.ops-alert-requested";
    private static final String SETTLEMENT_OPS = "central.settlement.ops-alert-requested";
    private static final String SET_CAUSE = "0193d4e7-1da0-7fa4-a501-f4c7b1632701";

    @Autowired
    DispatchRootAlerts dispatchRoot;

    private ObjectNode nameConflict(String tenant, int change) {
        return request(
                        "TNT_NAME_CONFLICT_REPEATED",
                        tenant + ":" + change,
                        "URGENT",
                        "{\"tenantId\":\"" + tenant + "\",\"infoChangeNo\":" + change + "}")
                .put("businessId", tenant)
                .put("target", "ROOT");
    }

    private ObjectNode overdue(String status) {
        String hold = status.equals("HOLD")
                ? ",\"holdReason\":\"MISMATCH\",\"holdStartedAt\":\"2027-01-01T02:00:00+09:00\""
                : "";
        return request(
                        "SET_UNCLOSED_OVERDUE",
                        SET_CAUSE,
                        "NORMAL",
                        "{\"tenantId\":\"001\",\"settlementMonth\":\"2026-12\",\"status\":\"" + status + "\"" + hold
                                + "}")
                .put("businessId", "001:2026-12")
                .put("target", "ROOT");
    }

    private void acceptRoot(String tenant, ObjectNode p) {
        String topic = p.path("alertType").asString().startsWith("TNT_") ? TENANT_OPS : SETTLEMENT_OPS;
        alerts.handle(event("EV-COM-01", tenant, p), topic);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "HOLD"})
    @DisplayName("F-NTF-03 월 정산 미확정과 이름 충돌을 동시에 중복 접수해도 ROOT만 한 번씩 받는다")
    void concurrentRoots(String status) throws Exception {
        var sent = new ConcurrentLinkedQueue<RootAlertChannel.Alert>();
        RootAlertChannel channel = alert -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            sent.add(alert);
            return new Result(Outcome.ACCEPTED, null);
        };
        Runnable receiveMonth = () -> acceptRoot("001", overdue(status));
        Runnable receiveConflict = () -> acceptRoot("001", nameConflict("001", 10));
        together(receiveMonth, receiveMonth);
        together(receiveConflict, receiveConflict);
        acceptRoot("001", nameConflict("001", 11));
        acceptRoot("002", nameConflict("002", 10));
        acceptRoot(
                "899",
                request(
                                "TNT_NUMBER_SHORTAGE",
                                "number-shortage",
                                "URGENT",
                                "{\"issuedTenantId\":\"899\",\"remainingCount\":100}")
                        .put("target", "ROOT")
                        .put("businessId", "899"));
        assertThat(count("delivery where status='PENDING'")).isEqualTo(5);
        assertThat(count("delivery_attempt")).isZero();
        Runnable send = () -> dispatchRoot.execute(channel);
        together(send, send);
        receiveConflict.run();
        receiveMonth.run();
        dispatchRoot.execute(channel);
        assertThat(sent).hasSize(4);
        assertThat(sent.stream().filter(a -> a.source().equals("TENANT")))
                .allSatisfy(a -> {
                    assertThat(a.priority()).isEqualTo("URGENT");
                    assertThat(a.kind()).isEqualTo("TNT_NAME_CONFLICT_REPEATED");
                    assertThat(a.businessId()).isEqualTo(a.tenant());
                    assertThat(a.causeId())
                            .isEqualTo(a.tenant() + ":"
                                    + json.readTree(a.params())
                                            .path("infoChangeNo")
                                            .asInt());
                })
                .extracting(RootAlertChannel.Alert::causeId)
                .containsExactlyInAnyOrder("001:10", "001:11", "002:10");
        var month = sent.stream()
                .filter(a -> a.source().equals("SETTLEMENT"))
                .findFirst()
                .orElseThrow();
        assertThat(month.tenant()).isEqualTo("001");
        assertThat(month.kind()).isEqualTo("SET_UNCLOSED_OVERDUE");
        assertThat(month.causeId()).isEqualTo(SET_CAUSE);
        assertThat(month.priority()).isEqualTo("NORMAL");
        assertThat(month.businessId()).isEqualTo("001:2026-12");
        assertThat(json.readTree(month.params())).isEqualTo(overdue(status).path("params"));
        assertThat(count("delivery where status='ACCEPTED' and channel='OPS'")).isEqualTo(4);
        assertThat(
                        count(
                                "delivery d join send_request r using(request_id) where d.status='PENDING' and d.channel='OPS' and r.kind='TNT_NUMBER_SHORTAGE' and r.tenant_id='899'"))
                .isOne();
        assertThat(count("delivery_attempt")).isEqualTo(4);
        assertThat(count("inbox_item")).isZero();
        assertThat(count("delivery where channel<>'OPS'")).isZero();
        for (var role : List.of(UserRole.CITIZEN, UserRole.CENTRAL_MASTER)) {
            assertThat(inbox.execute(InboxCommand.builder()
                                    .accountId("a")
                                    .role(role)
                                    .action(InboxCommand.Action.COUNT)
                                    .build())
                            .getUnreadCount())
                    .isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "TNT"})
    @DisplayName("F-NTF-03 ROOT 저장과 재시도 직전 최초 기한 정각부터 전달을 중단한다")
    void deadlineRoot(String kind) {
        var p = kind.equals("OPEN") ? overdue("OPEN") : nameConflict("001", 10);
        var end = at.plusHours(24);
        for (var instant : List.of(end, end.plusSeconds(1))) {
            time.fixed = instant.toInstant();
            acceptRoot("001", p);
        }
        assertThat(count("send_request")).isZero();
        assertThat(count("delivery")).isZero();
        time.fixed = at.toInstant();
        acceptRoot("001", p);
        dispatchRoot.execute(a -> new Result(Outcome.TEMP_FAILED, end.minusHours(1)));
        assertThat(count("delivery where status='TEMP_FAILED' and next_attempt_at is not null"))
                .isOne();
        acceptRoot("001", p.put("validUntil", end.plusDays(1).toString()));
        dispatchRoot.execute(a -> {
            throw new AssertionError("early");
        });
        time.fixed = end.toInstant();
        dispatchRoot.execute(a -> {
            throw new AssertionError("expired");
        });
        assertThat(count("delivery where status='SKIPPED' and next_attempt_at is null"))
                .isOne();
        assertThat(count("delivery_attempt where reason='EXPIRED'")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 ROOT 일시 미접수만 재시도하고 영구 거절과 결과 불명은 다시 보내지 않는다")
    void failedRoot() throws Exception {
        time.fixed = at.toInstant();
        acceptRoot("001", overdue("HOLD"));
        acceptRoot("001", nameConflict("001", 10));
        acceptRoot("001", nameConflict("001", 11));
        acceptRoot("001", nameConflict("001", 12));
        dispatchRoot.execute(a -> {
            if (a.causeId().equals("001:10")) throw new IllegalStateException();
            if (a.causeId().equals("001:11")) return new Result(Outcome.PERM_FAILED, null);
            if (a.causeId().equals("001:12")) return new Result(Outcome.UNKNOWN, at.plusMinutes(1));
            return new Result(Outcome.TEMP_FAILED, at.plusHours(1));
        });
        time.fixed = at.plusHours(1).toInstant();
        Runnable retry = () -> dispatchRoot.execute(a -> {
            assertThat(a.kind()).isEqualTo("SET_UNCLOSED_OVERDUE");
            assertThat(a.validUntil()).isEqualTo(at.plusHours(24));
            return new Result(Outcome.ACCEPTED, null);
        });
        together(retry, retry);
        dispatchRoot.execute(a -> {
            throw new AssertionError("duplicate");
        });
        assertThat(count("delivery_attempt")).isEqualTo(5);
        assertThat(count("delivery_attempt where result='TEMP_FAILED' and attempt_no=1"))
                .isOne();
        assertThat(count("delivery_attempt where result='ACCEPTED' and attempt_no=2"))
                .isOne();
        assertThat(count(
                        "delivery_attempt where result='UNKNOWN' and reason='OPS_UNKNOWN' and finished_at is not null"))
                .isEqualTo(2);
        assertThat(count("delivery where next_attempt_at is not null")).isZero();
        for (String state : List.of("PERM_FAILED", "ACCEPTED"))
            assertThat(count("delivery where status='" + state + "'")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E1 ROOT 발신 토픽·대상·지자체·우선순위와 원인·업무 번호를 대조한다")
    void invalidRoot() {
        for (var p : List.of(nameConflict("001", 10), overdue("OPEN"))) {
            boolean urgent = p.path("priority").asString().equals("URGENT");
            var other = urgent ? SETTLEMENT_OPS : TENANT_OPS;
            assertThatThrownBy(() -> alerts.handle(event("EV-COM-01", "001", p), other))
                    .isInstanceOf(UnreadableEventException.class);
            assertThatThrownBy(() -> acceptRoot("002", p)).isInstanceOf(UnreadableEventException.class);
            for (var invalid : List.of(
                    p.deepCopy().put("priority", urgent ? "NORMAL" : "URGENT"),
                    p.deepCopy().put("target", "CENTRAL_MASTER"),
                    p.deepCopy().put("causeId", urgent ? "001:9" : "ref"),
                    p.deepCopy().put("businessId", urgent ? "002" : "001:2026-11"))) {
                assertThatThrownBy(() -> acceptRoot("001", invalid)).isInstanceOf(UnreadableEventException.class);
            }
        }
        assertThatThrownBy(() -> acceptRoot("001", nameConflict("001", 0)))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("send_request")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 E1 월 정산의 정산월·상태와 HOLD 사유·시작 시각을 확인한다")
    void invalidMonth() {
        for (var key : List.of("tenantId", "status", "holdReason", "holdStartedAt", "settlementMonth")) {
            var p = overdue("HOLD");
            ((ObjectNode) p.path("params")).remove(key);
            assertThatThrownBy(() -> acceptRoot("001", p)).isInstanceOf(UnreadableEventException.class);
        }
        for (var entry : Map.of(
                        "settlementMonth",
                        "2026-13",
                        "holdReason",
                        "DATA_MISMATCH",
                        "holdStartedAt",
                        "2027-01-01",
                        "status",
                        "CLOSED")
                .entrySet()) {
            var p = overdue("HOLD");
            ((ObjectNode) p.path("params")).put(entry.getKey(), entry.getValue());
            if (entry.getKey().equals("settlementMonth")) p.put("businessId", "001:2026-13");
            assertThatThrownBy(() -> acceptRoot("001", p)).isInstanceOf(UnreadableEventException.class);
        }
        var open = overdue("OPEN");
        ((ObjectNode) open.path("params")).put("holdReason", "MISMATCH");
        assertThatThrownBy(() -> acceptRoot("001", open)).isInstanceOf(UnreadableEventException.class);
        assertThat(count("delivery")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 같은 토픽의 다른 업무 필드를 제외하고 긴급 경보부터 모의 채널에 전달한다")
    void rootPayload() {
        var open = overdue("OPEN");
        ((ObjectNode) open.path("params")).put("source", "RECON").put("holdDetail", "discard");
        var conflict = nameConflict("001", 10);
        ((ObjectNode) conflict.path("params")).put("remainingCount", 100);
        acceptRoot("001", open);
        var envelope = event("EV-COM-01", "001", conflict);
        alerts.handle(envelope, TENANT_OPS);
        alerts.handle(envelope, TENANT_OPS + ".notification-central.retry-1000");
        var sent = new ArrayList<RootAlertChannel.Alert>();
        dispatchRoot.execute(a -> {
            sent.add(a);
            return new Result(Outcome.ACCEPTED, null);
        });
        assertThat(sent).extracting(RootAlertChannel.Alert::source).containsExactly("TENANT", "SETTLEMENT");
        assertThat(json.readTree(sent.getFirst().params()))
                .isEqualTo(nameConflict("001", 10).path("params"));
        assertThat(json.readTree(sent.getLast().params()))
                .isEqualTo(overdue("OPEN").path("params"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"send_request", "delivery"})
    @DisplayName("F-NTF-03 E5 요청과 전달 중 이른 기한에 도달한 최초 시도와 재시도를 생략한다")
    void shorterRootDeadline(String table) {
        time.fixed = at.toInstant();
        acceptRoot("001", overdue("HOLD"));
        dispatchRoot.execute(a -> new Result(Outcome.TEMP_FAILED, at.plusMinutes(1)));
        acceptRoot("001", nameConflict("001", 10));
        db.sql("update " + table + " set expires_at=?").param(at.plusHours(1)).update();
        time.fixed = at.plusHours(1).toInstant();
        dispatchRoot.execute(a -> {
            throw new AssertionError("expired");
        });
        time.fixed = at.plusHours(2).toInstant();
        dispatchRoot.execute(a -> {
            throw new AssertionError("late");
        });
        assertThat(count("delivery where status='SKIPPED' and next_attempt_at is null"))
                .isEqualTo(2);
        assertThat(count("delivery_attempt where result='SKIPPED' and reason='EXPIRED'"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-NTF-03 기존 대기 건도 종류별 허용 필드만 전달하고 잘못된 업무 번호는 생략한다")
    void legacyRoot() {
        acceptRoot("001", nameConflict("001", 10));
        acceptRoot("001", overdue("HOLD"));
        var second = overdue("OPEN")
                .put("causeId", "0193d4e7-1da0-7fa4-a501-f4c7b1632702")
                .put("businessId", "001:2026-11");
        ((ObjectNode) second.path("params")).put("settlementMonth", "2026-11");
        acceptRoot("001", second);
        db.sql("""
            UPDATE send_request SET payload=payload || CASE WHEN business_ref='001:2026-11'
                       THEN '{"settlementMonth":"2026-10"}'::jsonb
                       ELSE '{"remainingCount":100,"reason":"discard"}'::jsonb END
            """).update();
        var sent = new ArrayList<RootAlertChannel.Alert>();
        dispatchRoot.execute(a -> {
            sent.add(a);
            return new Result(Outcome.ACCEPTED, null);
        });
        assertThat(sent).extracting(RootAlertChannel.Alert::causeId).containsExactly("001:10", SET_CAUSE);
        assertThat(json.readTree(sent.getFirst().params()))
                .isEqualTo(nameConflict("001", 10).path("params"));
        assertThat(json.readTree(sent.getLast().params()))
                .isEqualTo(overdue("HOLD").path("params"));
        assertThat(count("delivery_attempt where result='SKIPPED' and reason='INVALID_ALERT'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("F-NTF-03 E3 미접수 결과 저장만 한 번 복구하고 반복 실패 시 UNKNOWN을 유지한다")
    void rootResultRollback(int failures) {
        time.fixed = at.toInstant();
        acceptRoot("001", overdue("OPEN"));
        var writes = new AtomicInteger();
        var calls = new AtomicInteger();
        RootAlertChannel channel = a -> {
            calls.incrementAndGet();
            time.onRead = () -> {
                if (!TransactionSynchronizationManager.isActualTransactionActive()) return;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        if (writes.incrementAndGet() <= failures)
                            throw new DataAccessResourceFailureException("simulated");
                    }
                });
            };
            return new Result(Outcome.TEMP_FAILED, at.plusHours(1));
        };
        if (failures == 1) dispatchRoot.execute(channel);
        else
            assertThatThrownBy(() -> dispatchRoot.execute(channel))
                    .isInstanceOf(DataAccessResourceFailureException.class);
        time.onRead = () -> {};
        dispatchRoot.execute(channel);
        assertThat(calls).hasValue(1);
        assertThat(writes).hasValue(2);
        assertThat(count("delivery_attempt")).isOne();
        if (failures == 1) {
            assertThat(count("delivery where status='TEMP_FAILED' and next_attempt_at is not null"))
                    .isOne();
            assertThat(count("delivery_attempt where result='TEMP_FAILED' and finished_at is not null"))
                    .isOne();
        } else {
            assertThat(count("delivery where status='UNKNOWN' and next_attempt_at is null"))
                    .isOne();
            assertThat(count("delivery_attempt where result='UNKNOWN' and finished_at is null"))
                    .isOne();
        }
    }

    @Test
    @DisplayName("F-NTF-03 E3 PostgreSQL 정밀도로 올린 재시도 시각도 만료 전이어야 한다")
    void rootRetryPrecision() {
        time.fixed = at.toInstant();
        var end = at.plusHours(24);
        var retryTimes = List.of(at, end, end.plusSeconds(1), end.minusNanos(1), end.minusNanos(1500));
        for (int i = 0; i < retryTimes.size(); i++) acceptRoot("001", nameConflict("001", 10 + i));
        dispatchRoot.execute(a -> new Result(
                Outcome.TEMP_FAILED, retryTimes.get(Integer.parseInt(a.causeId().substring(4)) - 10)));
        assertThat(count("delivery where status='TEMP_FAILED' and next_attempt_at is null"))
                .isEqualTo(4);
        assertThat(count("delivery where next_attempt_at=expires_at-interval '1 microsecond'"))
                .isOne();
        time.fixed = end.minusNanos(1000).toInstant();
        dispatchRoot.execute(a -> {
            assertThat(a.causeId()).isEqualTo("001:14");
            time.fixed = end.toInstant();
            return new Result(Outcome.TEMP_FAILED, end.plusSeconds(1));
        });
        assertThat(count("delivery_attempt where reason='EXPIRED'")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 EV-COM-01 최초 기한을 고정하고 ROOT 운영 채널 외에는 아무것도 만들지 않는다")
    void ops() {
        var p = request("BIK_REPAIR_DELAY", "bike", "URGENT", "{\"tenantId\":\"001\"}")
                .put("target", "ROOT")
                .put("occurredAt", at.minusHours(2).toString());
        String topic = "001.bike.ops-alert-requested";
        alerts.handle(event("EV-COM-01", "001", p), topic);
        p.put("validUntil", at.plusDays(2).toString());
        alerts.handle(event("EV-COM-01", "001", p), topic);
        assertThat(count("inbox_item")).isZero();
        assertThat(
                        count(
                                "delivery d join send_request r using(request_id) where d.channel='OPS' and d.expires_at=r.requested_at+interval '24 hours' and r.requested_at=r.occurred_at+interval '2 hours'"))
                .isOne();
        assertThatThrownBy(() -> alerts.handle(event("EV-COM-01", "001", p), "001.prediction.ops-alert-requested"))
                .isInstanceOf(UnreadableEventException.class);
        p.put("target", "CENTRAL_MASTER");
        assertThatThrownBy(() -> alerts.handle(event("EV-COM-01", "001", p), topic))
                .isInstanceOf(UnreadableEventException.class);
        assertThat(count("send_request")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 E6 만료·OS 차단·수신 거부·미등록 기기는 건너뛰고 이후 등록도 전달을 늘리지 않는다")
    void skipAndKeep() {
        db.sql(
                        "INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES ('a','expired','ON','GRANTED',1)")
                .update();
        db.sql("""
            INSERT INTO push_registration(device_id,account_id,session_id,absolute_expires_at,token_key,token_cipher,revision)
            VALUES ('expired','a','s',?,'expired-key','x',1)
            """).param(at.plusMinutes(10)).update();
        time.fixed = at.plusMinutes(10).toInstant();
        db.sql("""
          INSERT INTO app_preference(account_id,device_id,choice,os_permission,revision) VALUES
          ('a','denied','OFF','DENIED',1),('a','off','OFF','GRANTED',1),('a','missing','ON','GRANTED',1)
          """).update();
        alerts.handle(returned("001"), RENT);
        assertThat(db.sql("SELECT reason FROM delivery_attempt")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("SESSION_EXPIRED", "OS_PERMISSION_DENIED", "CHOICE_OFF", "NOT_REGISTERED");
        register("a", "new", "new", 1);
        alerts.handle(returned("001"), RENT);
        assertThat(count("delivery where status='PENDING'")).isZero();
        assertThat(count("inbox_item")).isOne();
    }

    @Test
    @DisplayName("F-NTF-03 EV-BIL-03 재배정 보완은 이전 담당자에게 해제로 보이지 않고 환불 안내는 활성 확인까지 대기한다")
    void pendingReassignment() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        bill(assignment(1, 7, "ASSIGNED"));
        bill(assignment(2, 8, "REASSIGNED").put("assigneeId", "other").putNull("assigneeVersion"));
        bill(assignment(2, 8, "REASSIGNED").put("assigneeId", "other"));
        assertThat(count("inbox_item where mark_reason='REASSIGNED'")).isOne();
        assertThat(count("delivery where status='PENDING'")).isZero();
        var refund = assignment(2, 8, null).put("assigneeId", "other");
        assertThatThrownBy(() -> bill(refund)).isInstanceOf(IllegalStateException.class);
        assertThat(count("inbox_item")).isEqualTo(2);
        alerts.handle(
                event(
                        "EV-ACC-08",
                        null,
                        json.createObjectNode()
                                .put("accountId", "other")
                                .put("status", "ACTIVE")
                                .put("changedAt", at.toString())
                                .put("stateVersion", 8)),
                STATUS);
        bill(refund);
        assertThat(count("inbox_item")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-NTF-03 EV-COM-01 청구 경보 필수값과 금지 금액을 검증하고 추가 중첩 자료를 저장하지 않는다")
    void billingOps() {
        String topic = "central.billing.ops-alert-requested";
        var p = request("BIL_CHARGE_CONFLICT", "case", "URGENT", "{}")
                .put("businessId", "rental")
                .put("target", "ROOT");
        var m = p.putObject("params").put("rentalId", "rental");
        assertThatThrownBy(() -> alerts.handle(event("EV-COM-01", "001", p), topic))
                .isInstanceOf(UnreadableEventException.class);
        m.put("revision", 1).put("amount", 100);
        assertThatThrownBy(() -> alerts.handle(event("EV-COM-01", "001", p), topic))
                .isInstanceOf(UnreadableEventException.class);
        m.remove("amount");
        m.putObject("extra").put("name", "synthetic");
        alerts.handle(event("EV-COM-01", "001", p), topic);
        assertThat(value("select payload::text from send_request"))
                .contains("revision")
                .doesNotContain("extra", "synthetic");
    }

    @ParameterizedTest
    @CsvSource({"true,1", "false,0"})
    @DisplayName("F-NTF-03 승계 이용권은 발급 시점의 유효기간 시작 여부만 푸시에 반영한다")
    void pass(boolean running, int count) {
        register("a", "dev", "s", 1);
        var p = request("BIL_SUCCESSION_PASS_ISSUED", "issue", "NORMAL", "{}")
                .put("target", "USER")
                .put("targetUserId", "a");
        var m = p.putObject("params").put("passId", "pass").put("isPeriodRunning", running);
        if (running) m.put("expiresAt", at.plusDays(3).toString());
        bill(p);
        m.put("isPeriodRunning", true).put("expiresAt", at.plusDays(3).toString());
        bill(p);
        assertThat(count("inbox_item")).isOne();
        assertThat(count("delivery")).isEqualTo(count);
    }

    @ParameterizedTest
    @CsvSource({"NEW,1", "EDIT,0"})
    @DisplayName("F-NTF-03 신고 답변 수정은 알림함만 남긴다")
    void reply(String change, int pushes) {
        register("a", "dev", "s", 1);
        var p = request("RPT_REPLY", "report:1", "NORMAL", "{}")
                .put("targetUserId", "a")
                .put("targetTenantId", "001");
        p.putObject("params")
                .put("changeKind", change)
                .put("reportType", "LOSS")
                .put("replySeq", 1);
        alerts.handle(event("EV-RPT-02", "001", p), "001.report.reply-alert-requested");
        assertThat(count("inbox_item")).isOne();
        assertThat(count("delivery")).isEqualTo(pushes);
    }

    @ParameterizedTest
    @CsvSource({
        "USAGE_RETURN,UNLOCK_FAIL,true,false,1",
        "USAGE_RETURN,RETURN_ISSUE,false,false,0",
        "LOSS,,false,true,1",
        "LOSS,,false,false,0",
        "INQUIRY,,true,true,0",
        "BREAKDOWN,,true,true,0"
    })
    @DisplayName("F-NTF-03 EV-RPT-01 신고 당시 이용 중인 경우에만 해당 접속에 팝업을 추가한다")
    void report(String type, String sub, boolean riding, boolean loss, int popups) {
        connect("one", "TENANT_MASTER", "001", null);
        var p = request("RPT_NEW_REPORT", "report", "NORMAL", "{}").put("targetTenantId", "001");
        p.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL");
        p.putObject("params")
                .put("reportType", type)
                .put("subType", sub)
                .put("isRidingAtReport", riding)
                .put("isLossInUse", loss);
        alerts.handle(event("EV-RPT-01", "001", p), "001.report.new-report-alert-requested");
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery")).isEqualTo(popups);
    }

    @Test
    @DisplayName("F-NTF-03 EV-TNT-05 중앙 MASTER만 저장하고 지역 계정의 접속을 대상으로 만들지 않는다")
    void tenant() {
        connect("local", "TENANT_MASTER", "001", null);
        var p = request("TNT_MASTER_ISSUABLE", "001:job", "NORMAL", "{}").put("businessId", "001");
        p.putArray("targetRoles").add("CENTRAL_MASTER");
        p.putObject("params").put("tenantId", "001").put("tenantName", "시험시").put("jobId", "job");
        alerts.handle(event("EV-TNT-05", "001", p), "central.tenant.master-issuable");
        assertThat(value("select target_id from send_request")).isEqualTo("CENTRAL_MASTER");
        assertThat(count("delivery")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 D-NTF-06 최초 팝업 미커밋 중 첫 수신 거부가 겹쳐도 다시 켠 뒤 대기 건은 남지 않는다")
    void concurrentOptOut(
            @Autowired ManageWebPreference preferences,
            @Autowired com.moduta.notification.application.intake.ReceiveAlert intake,
            @Autowired org.springframework.transaction.support.TransactionTemplate tx)
            throws Exception {
        connect("one", "TENANT_MASTER", "001", null);
        var off = WebPreferenceCommand.builder()
                .accountId("one")
                .role(UserRole.TENANT_MASTER)
                .popupEnabled(false)
                .build();
        var on = WebPreferenceCommand.builder()
                .accountId("one")
                .role(UserRole.TENANT_MASTER)
                .popupEnabled(true)
                .build();
        var saved = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.executeWithoutResult(state -> {
                intake.execute(
                        "STATION",
                        "EV-STN-02",
                        "001",
                        at,
                        inspection("first", false, at).payload());
                saved.countDown();
                try {
                    assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
            }));
            assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();
            var disable = pool.submit(() -> preferences.execute(off));
            try {
                assertThatThrownBy(() -> disable.get(300, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
            } finally {
                finish.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
            disable.get(10, TimeUnit.SECONDS);
        }
        preferences.execute(on);
        assertThat(value("select status from delivery")).isEqualTo("SKIPPED");
        assertThat(value("select reason from delivery_attempt")).isEqualTo("POPUP_OFF");
    }

    @Test
    @DisplayName("F-NTF-03 EV-FOP-03 긴급 회수 대상과 방문지를 기사에게 안내하고 저장 후 10분 기한을 지킨다")
    void urgent() {
        register("a", "device", "s", 1);
        var p = request("FOP_URGENT_RECOVERY_ASSIGNED", "task:1", "URGENT", "{}")
                .put("businessId", "task")
                .put("targetUserId", "a")
                .put("targetTenantId", "001")
                .put("validUntil", at.plusMinutes(10).toString());
        p.putObject("params")
                .put("taskId", "task")
                .put("assignSeq", 1)
                .put("changeType", "ASSIGN")
                .put("cause", "ADMIN_URGENT")
                .put("planVersion", 1)
                .put("bikeNo", "test-bike")
                .put("newStationId", "test-station");
        alerts.handle(event("EV-FOP-03", "001", p), "001.field-ops.work-alert-requested");
        var detail = openApp(UserRole.DRIVER);
        assertThat(detail.getItem().body()).contains("test-bike", "작업 내역에서 방문지").doesNotContain("test-station");
        assertThat(detail.getParams().path("newStationId").asString()).isEqualTo("test-station");
        assertThat(
                        count(
                                "delivery d join send_request r using(request_id) where d.expires_at=r.occurred_at+interval '10 minutes'"))
                .isOne();
    }

    @Test
    @DisplayName("F-NTF-03 NF-NTF-45·54·55 발행자 11곳 경보 44종을 원인별로 두 번 받아도 ROOT에만 한 번씩 저장한다")
    void opsCatalog() {
        String cases = """
            001.rental RNT_COMM_OUTAGE {"tenantId":"001","startedAt":"2026-12-31T12:00Z","lostBikeCount":3}
            001.rental RNT_BIKE_APPLY_DELAY {"tenantId":"001","bikeNo":"bike","reasonType":"REPAIR","setSeq":1}
            001.rental RNT_COPY_SYNC_FAILED {"tenantId":"001","target":"BIKE","failedSince":"2026-12-31T12:00Z"}
            001.rental RNT_COPY_DIFF_LARGE {"tenantId":"001","target":"STATION","changedCount":7,"totalCount":20}
            001.rental RNT_FEE_APPLY_DELAY {"tenantId":"001","pendingCount":42,"oldestConfirmedAt":"2026-12-31T12:00Z"}
            central.billing BIL_CORRECTION_REJECTED {"rentalId":"ref","revision":1,"rejectReason":"MISMATCH"}
            central.billing BIL_CHARGE_CONFLICT {"rentalId":"ref","revision":2}
            central.billing BIL_PAYMENT_RESULT_MISMATCH {"caseType":"RESULT_MISMATCH","targetType":"ORDER"}
            central.billing BIL_REFUND_RESULT_MISMATCH {"caseType":"RESULT_MISMATCH","targetType":"DIFF_REFUND"}
            central.billing BIL_WITHDRAWAL_CONFLICT {"lockedWithdrawalRequestId":null}
            central.billing BIL_CHECK_OVERDUE {"targetType":"PASS_REFUND","checkCount":11}
            central.billing BIL_USAGE_MARK_STALE {"usageCount":1,"tenantIds":["001"]}
            central.payment PAY_PAYMENT_UNRESOLVED {"paymentId":"p","amount":300,"checkCount":11}
            central.payment PAY_REFUND_UNRESOLVED {"paymentId":"p","refundId":"r","amount":300,"checkCount":11}
            central.payment PAY_ABNORMAL_CANCEL_UNRESOLVED {"paymentId":"p","amount":300,"checkCount":11}
            central.payment PAY_ABNORMAL_CANCELED {"paymentId":"p","amount":300}
            central.payment PAY_ABNORMAL_CANCEL_REJECTED {"paymentId":"p","amount":300,"declineReason":"NOT_APPROVED"}
            central.settlement SET_UNCLOSED_OVERDUE {"tenantId":"001","settlementMonth":"2026-12","status":"OPEN"}
            central.settlement SET_ANOMALY_ISOLATED {"targetType":"REFUND","reason":"CLOSED_MONTH","source":"RECON"}
            central.mileage MIL_NO_ANNUAL_BUDGET {"targetMonth":"2026-12"}
            central.mileage MIL_REFUND_RECONCILE_DELAYED {"tenantId":"001","targetDate":"2026-12-31","delayedMinutes":61}
            central.mileage MIL_REFUND_MISMATCH {"tenantId":"001","targetDate":"2026-12-31","paymentCount":2,"localCount":1,"paymentSum":"500","localSum":"200"}
            central.mileage MIL_EARN_RECONCILE_EXCLUDED {"tenantId":"001","noResponseDays":7}
            001.prediction PRD_REFRESH_STOPPED {"tenantId":"001","apis":[{"api":"FORECAST","reason":"API_ERROR"}]}
            001.prediction PRD_REFRESH_RECOVERED {"tenantId":"001","apis":[{"api":"TRUCK","lastSuccessBaseAt":"2026-12-31T12:00Z"}]}
            001.prediction PRD_FIRST_REFRESH_FAILED {"tenantId":"001","apis":[{"api":"MILEAGE","firstFailedBaseAt":"2026-12-31T12:00Z","reason":"API_ERROR"}]}
            001.prediction PRD_EXPORT_FAILED {"tenantId":"001","exportType":"STATION_MASTER","targetDate":"2026-12-31"}
            001.bike BIK_REPAIR_DELAY {"tenantId":"001"}
            001.bike BIK_INVALID_RELEASE {"tenantId":"001","reasonType":"REPAIR","requestSeq":1}
            001.bike BIK_UNKNOWN_BIKE {"tenantId":"001","reasonType":"REPAIR","requestSeq":2}
            001.bike BIK_BAD_INTAKE {"tenantId":"001"}
            001.integration ITG_ASSET_STALLED {"errorClass":"ITG_ASSET_STALLED"}
            001.integration ITG_RETRY_EXHAUSTED {"errorClass":"ITG_STATE_UNAVAILABLE"}
            001.integration ITG_ASSET_UNRESOLVED {"errorClass":"ITG_ASSET_REPLY_MISSING"}
            central.account ACC_DRIVER_STOP_UNRESOLVED {"tenantId":"001","driverId":"driver","checkCount":10}
            central.account ACC_WITHDRAWAL_UNRESOLVED {"rentalLock":"APPROVED","billingLock":"UNKNOWN","checkCount":10}
            central.account ACC_TENANT_FOLLOWUP_FAILED {"tenantId":"001","changeNo":1,"pendingCount":1}
            central.tenant TNT_UNKNOWN_TENANT_EVENT {"tenantId":"001","sourceEvent":"EV-ACC-07"}
            central.tenant TNT_NUMBER_SHORTAGE {"issuedTenantId":"001","remainingCount":100}
            central.tenant TNT_COPY_ACK_MISSING {"tenantId":"001","changeNo":4,"changeType":"APPLY","attemptCount":2}
            central.tenant TNT_NAME_CONFLICT_REPEATED {"tenantId":"001","infoChangeNo":11}
            central.policy POL_NOTICE_UNCONFIRMED {"tenantId":"001","reservationId":"reservation","changeNo":1}
            central.policy POL_TERMINATION_STALLED {"tenantId":"001","appliedNo":4}
            central.policy POL_RECOVERY_IMPOSSIBLE {"tenantId":"001","appliedNo":4}
            """;
        for (String line : cases.lines().toList()) {
            var parts = line.split(" ", 3);
            String kind = parts[1];
            String priority = Set.of("SET_UNCLOSED_OVERDUE", "PRD_REFRESH_RECOVERED", "PRD_EXPORT_FAILED")
                            .contains(kind)
                    ? "NORMAL"
                    : "URGENT";
            String tenant = Set.of(
                                    "BIL_USAGE_MARK_STALE",
                                    "BIL_WITHDRAWAL_CONFLICT",
                                    "ACC_WITHDRAWAL_UNRESOLVED",
                                    "MIL_NO_ANNUAL_BUDGET")
                            .contains(kind)
                    ? null
                    : "001";
            String cause = switch (kind) {
                case "TNT_NAME_CONFLICT_REPEATED" -> "001:11";
                case "SET_UNCLOSED_OVERDUE" -> SET_CAUSE;
                default -> "ref";
            };
            var p = request(kind, cause, priority, parts[2]).put("target", "ROOT");
            if (kind.equals("TNT_NAME_CONFLICT_REPEATED")) p.put("businessId", "001");
            if (kind.equals("SET_UNCLOSED_OVERDUE")) p.put("businessId", "001:2026-12");
            for (int i = 0; i < 2; i++) alerts.handle(event("EV-COM-01", tenant, p), parts[0] + ".ops-alert-requested");
        }
        assertThat(count("send_request where target_type='OPS' and target_id='ROOT'"))
                .isEqualTo(44);
        assertThat(count("delivery where channel='OPS' and status='PENDING'")).isEqualTo(44);
        assertThat(count("inbox_item")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 NF-NTF-50 월 예산 배정 실패와 두 차례 소진은 중앙 MASTER 알림함만 쓴다")
    void budget() {
        String topic = "central.mileage.alert-requested";
        var failed = request("MIL_ALLOCATION_FAILED", "ALLOCATION_FAILED:2027-01", "NORMAL", "{}");
        failed.putArray("targetRoles").add("CENTRAL_MASTER");
        failed.putObject("params").put("targetMonth", "2027-01").put("fiscalYear", 2027);
        for (int i = 0; i < 2; i++) {
            alerts.handle(event("EV-MIL-02", null, failed), topic);
            for (int seq = 1; seq <= 2; seq++) {
                var p = request("MIL_BUDGET_EXHAUSTED", "2027-01:001:" + seq, "NORMAL", "{}");
                p.putArray("targetRoles").add("CENTRAL_MASTER");
                p.putObject("params")
                        .put("tenantId", "001")
                        .put("targetMonth", "2027-01")
                        .put("remaining", "0")
                        .put("exhaustSeq", seq);
                alerts.handle(event("EV-MIL-02", "001", p), topic);
            }
        }
        assertThat(count("send_request where target_id='CENTRAL_MASTER'")).isEqualTo(3);
        assertThat(count("delivery")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 NF-NTF-52 원본 정정은 표시 항목만 남기고 지자체 MASTER에게 한 번 저장한다")
    void correction() {
        String topic = "001.integration.source-correction-requested";
        String reference = "0193d4e7-1da0-7fa4-a501-f4c7b1632005";
        var p = request("ITG_SOURCE_CORRECTION", "0193d4e7-1da0-7fa4-a501-f4c7b1632016", "NORMAL", "{}")
                .put("businessId", reference)
                .put("targetTenantId", "001");
        p.putArray("targetRoles").add("TENANT_MASTER");
        p.putObject("params").put("errorClass", "ITG_NAME_MISMATCH").put("name", "synthetic");
        var invalidClass = p.deepCopy();
        invalidClass.putObject("params").put("errorClass", "ITG_NAME_MISMATCH synthetic");
        for (var invalid : List.of(
                invalidClass,
                p.deepCopy().put("businessId", "synthetic"),
                p.deepCopy().put("causeId", "synthetic"))) {
            assertThatThrownBy(() -> alerts.handle(event("EV-ITG-01", "001", invalid), topic))
                    .isInstanceOf(UnreadableEventException.class);
        }
        assertThat(count("send_request")).isZero();
        for (int i = 0; i < 2; i++) alerts.handle(event("EV-ITG-01", "001", p), topic);
        assertThat(value("select payload::text from send_request")).doesNotContain("synthetic");
        assertThat(value("select body from inbox_item")).contains(reference, "ITG_NAME_MISMATCH");
        assertThat(count("delivery")).isZero();
    }

    @Test
    @DisplayName("F-NTF-01 E3·F-NTF-03 마지막 설정 순서만 높아진 기기는 현재 등록 순서와 토큰을 쓴다")
    void preservedToken() {
        register("a", "device", "s", 1);
        db.sql("UPDATE app_preference SET revision=2 WHERE device_id='device'").update();
        db.sql("UPDATE device_cursor SET revision=2 WHERE device_id='device'").update();
        alerts.handle(returned("001"), RENT);
        assertThat(count("delivery where status='PENDING' and registration_revision=1 and token_key='key-device'"))
                .isOne();
    }

    @Test
    @DisplayName("F-NTF-03 EV-ACC-11 아웃박스 봉투와 보안 알림 본문의 저장 정밀도 차이로 24시간 알림을 누락하지 않는다")
    void nanos() {
        var precise = at.plusNanos(320);
        var p = security("PASSWORD_RESET")
                .put("occurredAt", precise.toString())
                .put("validUntil", precise.plusDays(1).toString());
        alerts.handle(event("EV-ACC-11", null, p), SECURITY);
        assertThat(count("send_request where expires_at=requested_at+interval '24 hours'"))
                .isOne();
    }

    @Test
    @DisplayName("F-NTF-03 NF-NTF-20 요금 정정과 차액 환불은 도착 순서와 무관하게 한 번씩 저장한다")
    void correctionAndRefund() {
        register("a", "device", "s", 1);
        var refund = request("BIL_DIFF_REFUND_COMPLETED", "refund", "NORMAL", "{}")
                .put("target", "USER")
                .put("targetUserId", "a")
                .put("businessId", "rental");
        refund.putObject("params")
                .put("rentalId", "rental")
                .put("refundAmount", 400)
                .put("cardCancelAmount", 300)
                .put("mileageRestoreAmount", 100);
        var correction = request("BIL_CHARGE_CORRECTED", "rental:2", "NORMAL", "{}")
                .put("target", "USER")
                .put("targetUserId", "a")
                .put("businessId", "rental");
        correction
                .putObject("params")
                .put("rentalId", "rental")
                .put("refundAmount", 400)
                .put("beforeAmount", 650)
                .put("afterAmount", 250);
        for (int i = 0; i < 2; i++) {
            bill(refund);
            bill(correction);
        }
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(value("select kind from delivery join send_request using(request_id)"))
                .isEqualTo("BIL_CHARGE_CORRECTED");
    }

    @ParameterizedTest
    @CsvSource({
        "INTAKE_DONE,INBOX,0",
        "LONG_UNRECOVERED,INBOX,0",
        "BREAKDOWN_CLEARED,INBOX,0",
        "UNREGISTERED_BIKE,INBOX_PUSH,1"
    })
    @DisplayName("F-NTF-03 NF-NTF-20 자동 종료와 미등록 거절은 사유에 맞는 채널로만 보낸다")
    void close(String reason, String channel, int pushes) {
        register("a", "device", "s", 1);
        var p = request("RPT_REPORT_CLOSED", "report", "NORMAL", "{}")
                .put("targetUserId", "a")
                .put("targetTenantId", "001");
        var params = p.putObject("params")
                .put("closeReason", reason)
                .put("channel", channel)
                .put("reportType", "BREAKDOWN")
                .put("bikeNo", "bike");
        String topic = "001.report.close-notice-requested";
        alerts.handle(event("EV-RPT-04", "001", p), topic);
        assertThat(count("delivery")).isEqualTo(pushes);
        params.put("channel", pushes == 0 ? "INBOX_PUSH" : "INBOX");
        assertThatThrownBy(() -> alerts.handle(event("EV-RPT-04", "001", p), topic))
                .isInstanceOf(UnreadableEventException.class);
    }

    @Test
    @DisplayName("F-NTF-03 D-NTF-55 확인 중 결제 결과와 일반 환불 실패만 최초 푸시 대상으로 저장한다")
    void billingDelivery() {
        register("a", "device", "session", 1);
        register("a", "ended", "old", 1);
        db.sql("insert into session_block(account_id,session_id,ended_at) values ('a','old',now())")
                .update();
        var samples = Map.of(
                "BIL_PAYMENT_SUCCEEDED", """
                    {"sourceType":"ARREARS_PAYMENT","paidArrearsCount":2}
                    """,
                "BIL_PAYMENT_FAILED", """
                    {"sourceType":"PASS_PURCHASE"}
                    """,
                "BIL_PASS_REFUND_COMPLETED", """
                    {"passId":"p","amount":1000,"cardCancelAmount":500,"mileageRestoreAmount":500}
                    """,
                "BIL_PASS_REFUND_FAILED", """
                    {"passId":"p","failReason":"REJECTED"}
                    """);
        samples.forEach((kind, params) -> {
            var p = request(kind, "order", "NORMAL", params)
                    .put("target", "USER")
                    .put("targetUserId", "a");
            alerts.handle(event("EV-BIL-03", "001", p), BILL);
            alerts.handle(event("EV-BIL-03", "001", p), BILL);
        });
        assertThat(count("send_request where target_type='APP' and target_id='a'"))
                .isEqualTo(4);
        assertThat(count("inbox_item")).isEqualTo(4);
        assertThat(db.sql("""
            select kind from delivery join send_request using(request_id)
            where channel='PUSH' and status='PENDING' and session_id='session'
            """).query(String.class).list())
                .containsExactlyInAnyOrder("BIL_PAYMENT_SUCCEEDED", "BIL_PAYMENT_FAILED", "BIL_PASS_REFUND_FAILED");
        assertThat(count("delivery join send_request using(request_id) where kind='BIL_PASS_REFUND_COMPLETED'"))
                .isZero();
        assertThat(count("delivery where session_id='old' and status='SKIPPED'"))
                .isEqualTo(3);
        assertThat(count("delivery")).isEqualTo(6);
    }

    @Test
    @DisplayName("F-NTF-03 EV-MIL-02 마일리지 적립은 실제 양쪽 지급액만 안내하고 합계가 다르면 저장하지 않는다")
    void mileageEarned() {
        register("a", "device", "session", 1);
        var p = request("MIL_EARNED", "ride", "NORMAL", "{}").put("targetUserId", "a");
        var params = p.putObject("params")
                .put("rentalId", "ride")
                .put("tenantId", "001")
                .put("rentPaid", 10)
                .put("returnPaid", 20)
                .put("totalPaid", 40);
        String topic = "central.mileage.alert-requested";
        assertThatThrownBy(() -> alerts.handle(event("EV-MIL-02", "001", p), topic))
                .isInstanceOf(UnreadableEventException.class);
        params.put("totalPaid", 30);
        alerts.handle(event("EV-MIL-02", "001", p), topic);
        assertThat(value("select body from inbox_item")).contains("대여 10P", "반납 20P", "총 30P");
        assertThat(count("delivery")).isZero();
    }

    @Test
    @DisplayName("F-NTF-03 D-NTF-43 기사 해제 시 해당 배정의 남은 푸시만 종료하고 새 해제와 새 담당자는 보존한다")
    void stopEarlierAssignment() {
        register("a", "a1", "s1", 1);
        register("a", "a2", "s2", 1);
        register("b", "b1", "s3", 1);
        field("a", 1, "ASSIGN");
        db.sql("update delivery set status='TEMP_FAILED' where session_id='s2'").update();
        db.sql("""
            insert into delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result)
            select delivery_id,1,tenant_id,now(),now(),'TEMP_FAILED' from delivery where session_id='s2'
            """).update();
        field("b", 2, "ASSIGN");
        field("a", 2, "RELEASE");
        field("a", 2, "RELEASE");
        assertThat(count("delivery where status='SKIPPED' and next_attempt_at is null and recipient_id='a'"))
                .isEqualTo(2);
        assertThat(count("delivery_attempt where reason='ASSIGNMENT_CHANGED'")).isEqualTo(2);
        assertThat(count("delivery_attempt where reason='ASSIGNMENT_CHANGED' and attempt_no=2"))
                .isOne();
        assertThat(count("delivery where status='PENDING' and recipient_id='b'"))
                .isOne();
        assertThat(count("delivery where status='PENDING' and recipient_id='a'"))
                .isEqualTo(2);
        assertThat(count("inbox_item")).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource({"PAUSED,true,true", "PAUSED,false,false", "ENDED,true,false", "ENDED,false,true"})
    @DisplayName("F-NTF-03 NF-NTF-30·44 운영 적용 확정 뒤 대여와 여러 장의 이용권을 각각 한 번 안내한다")
    void confirmedOperation(String state, boolean rentalFirst, boolean enabled) {
        register("a", "device", "s", 1);
        if (!enabled)
            db.sql("update app_preference set revision=revision+1,choice='OFF' where account_id='a'")
                    .update();
        var rent = request("TENANT_STOPPED", "ride:TENANT_STOPPED:2", "BULK", "{}")
                .put("targetUserId", "a")
                .put("businessId", "ride")
                .put("validUntil", at.plusHours(72).toString());
        rent.putObject("params").put("tenantStatus", state).put("appliedNo", 2);
        var bill = request("BIL_TENANT_" + state, "001:2:a", "BULK", "{}")
                .put("target", "USER")
                .put("targetUserId", "a")
                .put("validUntil", at.plusHours(72).toString());
        var params = bill.putObject("params").put("passId", "p1").putNull("tenantName");
        Runnable rental = () -> alerts.handle(event("EV-RNT-07", "001", rent), RENT);
        Runnable billing = () -> alerts.handle(event("EV-BIL-03", "001", bill), BILL);
        (rentalFirst ? rental : billing).run();
        assertThat(count("inbox_item")).isOne();
        (rentalFirst ? billing : rental).run();
        params.put("passId", "p2");
        billing.run();
        rental.run();
        assertThat(count("inbox_item")).isEqualTo(2);
        assertThat(count("delivery where status='PENDING' and channel='PUSH'")).isEqualTo(enabled ? 2 : 0);
        assertThat(
                        value(
                                "select body from inbox_item join send_request using(request_id) where source_service='BILLING'"))
                .contains("미납 내역", state.equals("PAUSED") ? "첫 유효 대여" : "환불");
    }

    @Test
    @DisplayName("F-NTF-03 EV-BIL-03 중간 배정을 건너뛴 보류 재배정은 실제 직전 알림만 재배정으로 표시한다")
    void skippedIntermediateReassignment() {
        connect("op", "BILLING_OPERATOR", null, 7L);
        status(7, "ACTIVE");
        bill(assignment(1, 7, "ASSIGNED"));
        bill(assignment(2, 7, "RELEASED"));
        bill(assignment(3, 7, "ASSIGNED"));
        bill(assignment(3, 7, null));
        var latest = assignment(5, 9, "REASSIGNED")
                .put("previousAssigneeId", "middle")
                .put("assigneeId", "last");
        bill(latest.deepCopy().putNull("assigneeVersion"));
        bill(assignment(4, 8, "REASSIGNED").put("assigneeId", "middle"));
        bill(latest);
        assertThat(
                        count(
                                "inbox_item join send_request using(request_id) where assignment_no=3 and mark_reason='REASSIGNED'"))
                .isEqualTo(2);
        assertThat(
                        count(
                                "inbox_item join send_request using(request_id) where assignment_no=1 and mark_reason='RELEASED'"))
                .isOne();
        assertThat(count("delivery where recipient_id='op' and status in ('PENDING','TEMP_FAILED')"))
                .isZero();
        assertThat(count("send_request where target_id='middle'")).isZero();
        assertThat(count("billing_assignment where operator_id='last' and assignment_no=5 and not is_pending"))
                .isOne();
    }

    @Test
    @DisplayName("F-NTF-01·03 수신 거부의 접속 조회 뒤 새 접속과 팝업 저장이 겹쳐도 재활성화 시 이전 팝업은 없다")
    void registerDuringOptOut(
            @Autowired ManageWebPreference preferences,
            @Autowired ManageWebConnection connections,
            @Autowired org.springframework.transaction.support.TransactionTemplate tx)
            throws Exception {
        var off = WebPreferenceCommand.builder()
                .accountId("one")
                .role(UserRole.TENANT_MASTER)
                .popupEnabled(false)
                .build();
        var on = WebPreferenceCommand.builder()
                .accountId("one")
                .role(UserRole.TENANT_MASTER)
                .popupEnabled(true)
                .build();
        var session = WebConnectionCommand.builder()
                .accountId("one")
                .role(UserRole.TENANT_MASTER)
                .tenantId("001")
                .sessionId("session-one");
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(state -> {
                preferences.execute(off);
                var future = pool.submit(() -> {
                    var registered = connections.execute(session.build());
                    alerts.handle(inspection("during-off", false, at), STATION);
                    return registered;
                });
                // 대기하지 않는 구현에서는 새 접속과 알림을 모두 커밋시킨 뒤 거부 거래를 끝낸다.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (!future.isDone()
                        && !db.sql(
                                        "SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))")
                                .query(Boolean.class)
                                .single()) {
                    if (System.nanoTime() > deadline) throw new AssertionError("새 접속 등록 대기 시간 초과");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                }
                return future;
            });
            var registered = Objects.requireNonNull(pending).get(20, TimeUnit.SECONDS);
            preferences.execute(on);
            assertThat(count("delivery where status in ('PENDING','TEMP_FAILED') and recipient_id='one'"))
                    .isZero();
            assertThat(registered.isPopupEnabled()).isFalse();
            assertThat(value("select reason from delivery_attempt")).isEqualTo("POPUP_OFF");
            assertThat(connections
                            .execute(session.connectionId(registered.getConnectionId())
                                    .build())
                            .getPopups())
                    .isEmpty();
        }
    }

    private InboxResult openApp(UserRole role) {
        return inbox.execute(InboxCommand.builder()
                .accountId("a")
                .role(role)
                .action(InboxCommand.Action.OPEN)
                .notificationId(value("select notification_id from inbox_item"))
                .build());
    }

    @Test
    @DisplayName("F-NTF-02·03 반납 완료 본문은 대여소 번호를 숨기고 상세 응답은 번호와 요금 상태를 유지한다")
    void returnStationDetails() {
        alerts.handle(returned("001"), RENT);
        var detail = openApp(UserRole.CITIZEN);
        assertThat(detail.getItem().body()).contains("반납했습니다", "요금 확인 중", "미납").doesNotContain("station");
        assertThat(detail.getParams().path("returnStationId").asString()).isEqualTo("station");
        assertThat(detail.getParams().path("feeAmount").isNull()).isTrue();
        assertThat(detail.getParams().has("lockReceivedAt")).isFalse();
    }

    @Test
    @DisplayName("F-NTF-02·03 기사 목적지 변경은 작업 내역으로 안내하고 새 대여소 번호는 상세에만 표시한다")
    void destinationDetails() {
        var p = request("FOP_DESTINATION_CHANGED", "task:2", "NORMAL", "{}")
                .put("targetTenantId", "001")
                .put("businessId", "task")
                .put("targetUserId", "a");
        p.putObject("params")
                .put("changeType", "DESTINATION")
                .put("cause", "AUTO")
                .put("planVersion", 1)
                .put("assignSeq", 2)
                .put("taskId", "task")
                .put("oldStationId", "old-station")
                .put("newStationId", "next-station");
        alerts.handle(event("EV-FOP-03", "001", p), "001.field-ops.work-alert-requested");
        var detail = openApp(UserRole.DRIVER);
        assertThat(detail.getItem().body())
                .contains("목적지", "작업 내역에서 방문지")
                .doesNotContain("old-station", "next-station");
        assertThat(detail.getParams().path("newStationId").asString()).isEqualTo("next-station");
    }

    @Test
    @DisplayName("F-NTF-03 D-NTF-55 뒤늦은 확정은 자전거와 시작·예정 시각을 한국 시각으로 표시하고 단순 예고와 구별한다")
    void lateConfirmedAndDueSoon() {
        register("a", "phone", "session", 1);
        db.sql(
                        "insert into app_preference(account_id,device_id,choice,os_permission,revision) values ('a','off','OFF','GRANTED',1)")
                .update();
        var start = at.toLocalDate().atTime(14, 20).atOffset(ZoneOffset.UTC);
        var due = start.plusHours(1);
        if (!due.isAfter(at.plusMinutes(1))) {
            start = start.plusDays(1);
            due = due.plusDays(1);
        }
        var late = request("LATE_CONFIRMED", "late", "URGENT", "{}")
                .put("validUntil", due.toString())
                .put("targetUserId", "a");
        late.putObject("params")
                .put("bikeNo", "001-000123")
                .put("startedAt", start.toString())
                .put("dueAt", due.toString());
        alerts.handle(event("EV-RNT-07", "001", late), RENT);
        alerts.handle(event("EV-RNT-07", "001", late), RENT);
        var kstDay = start.toLocalDate();
        String started = kstDay.getMonthValue() + "월 " + kstDay.getDayOfMonth() + "일 23:20";
        String expected =
                kstDay.plusDays(1).getMonthValue() + "월 " + kstDay.plusDays(1).getDayOfMonth() + "일 00:20";
        assertThat(value("select body from inbox_item")).contains("001-000123", started, expected);
        assertThat(
                        count(
                                "delivery d join send_request r using(request_id) where d.status='PENDING' and d.channel='PUSH' and d.session_id='session' and d.expires_at=r.expires_at"))
                .isOne();
        assertThat(count("delivery_attempt where reason='CHOICE_OFF'")).isOne();
        var soon = request("DUE_SOON", "soon", "NORMAL", "{}")
                .put("validUntil", due.toString())
                .put("targetUserId", "a");
        soon.putObject("params").put("dueAt", due.toString());
        alerts.handle(event("EV-RNT-07", "001", soon), RENT);
        assertThat(value("select body from inbox_item join send_request using(request_id) where kind='DUE_SOON'"))
                .isEqualTo("반납 예정 시각은 " + expected + "입니다.");
    }

    @Test
    @DisplayName("F-NTF-03 기사 중지 뒤늦은 거절과 도난 보류 재알림의 미합의 팝업은 기본값에서 꺼져 있다")
    void proposedPopupsRemainOff() {
        connect("one", "TENANT_MASTER", "001", null);
        var stop = request("ACC_DRIVER_STOP_REJECTED_LATE", "stop", "NORMAL", "{}")
                .put("targetTenantId", "001")
                .put("requesterId", "one");
        stop.putArray("targetRoles").add("TENANT_MASTER");
        stop.putObject("params").put("driverId", "driver").put("rejectReason", "ON_DUTY");
        alerts.handle(event("EV-ACC-09", "001", stop), "central.account.alert-requested");
        var theft = request("RPT_THEFT_HOLD_REALERT", "report", "NORMAL", "{}").put("targetTenantId", "001");
        theft.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL").add("CENTRAL_MASTER");
        theft.putObject("params")
                .put("realertScope", "TENANT_AND_CENTRAL")
                .put("receivedAt", at.minusDays(2).toString());
        alerts.handle(event("EV-RPT-03", "001", theft), "001.report.theft-hold-realert-requested");
        assertThat(count("inbox_item")).isEqualTo(4);
        assertThat(count("delivery")).isZero();
    }
}
