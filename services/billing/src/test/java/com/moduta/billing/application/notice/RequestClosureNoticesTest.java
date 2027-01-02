package com.moduta.billing.application.notice;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.copy.ApplyTenantStatus;
import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.billing.domain.notice.ClosureNoticeJobRepository;
import com.moduta.billing.domain.notice.ClosureNoticeSentRepository;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.event.testing.OutboxEvents.Saved;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@BillingTest
class RequestClosureNoticesTest {

    private static final String JOBS = """
            SELECT tenant_id || ' ' || applied_no || ' ' || job_status || ' ' || coalesce(last_user_id, '-')
            FROM closure_notice_job ORDER BY tenant_id, applied_no
            """;

    @Autowired
    RequestClosureNotices requestClosureNotices;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    ClosureNoticeJobRepository jobs;

    @Autowired
    ClosureNoticeSentRepository sent;

    @Autowired
    TenantSnapshotRepository snapshots;

    @Autowired
    PassRepository passes;

    @Autowired
    AlertPort alerts;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @ParameterizedTest
    @ValueSource(strings = {"PAUSED", "ENDED"})
    @DisplayName("F-BIL-22 2·3단계·EV-BIL-03 만료 전 발급과 환불 중 이용권의 보유자에게만 대량 알림을 한 번씩 요청하고 작업을 끝낸다")
    void alertsHolders(String status) {
        fixture.addTenant("001", status);
        addJob("001", status, START);
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001", "ISSUED", START.plusSeconds(1), START.minusDays(1));
        fixture.addPass("P3", "U3", "001", "REFUNDING", null, START.minusDays(1));
        fixture.addPass("P4", "U4", "001", "REFUNDING", START.minusDays(1), START.minusDays(3));
        fixture.addPass("P5", "U5", "001");
        fixture.addArrears("A5", "U5", "001", 1_000);
        fixture.addPass("P6", "U6", "001", "ISSUED", START, START.minusDays(1));
        fixture.addPass("P7", "U7", "001", "REFUNDED", null, START.minusDays(1));
        fixture.addPass("P8", "U8", "001", "VOID", null, START.minusDays(1));
        fixture.addPass("P9", "U9", "002");

        requestClosureNotices.execute();
        requestClosureNotices.execute();

        List<Saved> requested = OutboxEvents.all(jdbc);
        assertThat(requested).extracting(Saved::messageKey).containsExactly("U1", "U2", "U3", "U4", "U5");
        assertThat(requested.getFirst()).satisfies(alert -> {
            assertThat(alert.eventType()).isEqualTo("EV-BIL-03");
            assertThat(alert.tenantId()).isEqualTo("001");
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_TENANT_" + status);
            assertThat(alert.payload().get("target").asString()).isEqualTo("USER");
            assertThat(alert.payload().get("targetUserId").asString()).isEqualTo("U1");
            assertThat(alert.payload().get("priority").asString()).isEqualTo("BULK");
            assertThat(alert.payload().get("occurredAt").asString()).isEqualTo("2026-12-24T09:00:00+09:00");
            assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-27T09:00:00+09:00");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo("001:3:U1");
            assertThat(alert.payload().get("businessId").asString()).isEqualTo("P1");
            assertThat(alert.payload().get("params").get("tenantName").asString())
                    .isEqualTo("가람시");
            assertThat(alert.payload().get("params").get("passId").asString()).isEqualTo("P1");
        });
        assertThat(fixture.texts("SELECT DISTINCT requested_by FROM closure_notice_sent"))
                .containsExactly("JOB");
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 DONE U5");
    }

    @Test
    @DisplayName("F-BIL-22 2단계·D-BIL-59 이용권이 여러 장인 회원에게는 대여에 먼저 쓸 한 장의 번호로 한 번만 알린다")
    void picksOnePass() {
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START);
        fixture.addPass("P11", "U1", "001", "ISSUED", null, START.minusDays(5));
        fixture.addPass("P12", "U1", "001", "ISSUED", START.plusHours(9), START.minusDays(1));
        fixture.addPass("P13", "U1", "001", "ISSUED", START.plusHours(3), START.minusDays(1));
        fixture.addPass("P21", "U2", "001", "REFUNDING", START.plusHours(1), START.minusDays(5));
        fixture.addPass("P22", "U2", "001", "ISSUED", null, START.minusDays(1));
        fixture.addPass("P23", "U2", "001", "ISSUED", null, START.minusDays(2));

        requestClosureNotices.execute();

        assertThat(OutboxEvents.all(jdbc))
                .extracting(alert -> alert.payload().get("params").get("passId").asString())
                .containsExactly("P13", "P23");
    }

    @Test
    @DisplayName("F-BIL-22 2단계·D-BIL-20 중지·종료 뒤 발급하며 이미 알린 회원에게는 다시 알리지 않는다")
    void skipsAlreadyAlerted() {
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START);
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001");
        sent.insertIssuedIfAbsent("001", 3, "U1");

        requestClosureNotices.execute();

        assertThat(OutboxEvents.all(jdbc)).extracting(Saved::messageKey).containsExactly("U2");
        assertThat(fixture.texts("SELECT user_id || ' ' || requested_by FROM closure_notice_sent ORDER BY 1"))
                .containsExactly("U1 ISSUE", "U2 JOB");
    }

    @Test
    @DisplayName("F-BIL-22 3단계 지자체 이름을 아직 받지 못했으면 이름 없이 알린다")
    void alertsWithoutName() {
        fixture.addTenant("001", "PAUSED");
        jdbc.sql("UPDATE tenant_snapshot SET tenant_name = NULL, info_change_no = NULL")
                .update();
        addJob("001", "PAUSED", START);
        fixture.addPass("P1", "U1", "001");

        requestClosureNotices.execute();

        assertThat(OutboxEvents.all(jdbc))
                .singleElement()
                .satisfies(alert -> assertThat(
                                alert.payload().get("params").get("tenantName").isNull())
                        .isTrue());
    }

    @Test
    @DisplayName("F-BIL-22 3단계 보유자가 없거나 묶음 크기와 꼭 같아도 작업을 끝낸다")
    void finishesAtBatchBoundary() {
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START);
        addHolders("001", 1_000);
        fixture.addTenant("002", "PAUSED");
        addJob("002", "PAUSED", START);

        requestClosureNotices.execute();

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 DONE U01000", "002 3 DONE -");
        assertThat(fixture.count("outbox_event")).isEqualTo(1_000);
    }

    @Test
    @DisplayName("F-BIL-22 3단계 둘째 묶음에서 멈추면 그 묶음만 되돌리고, 다음에 마지막으로 처리한 회원 다음부터 이어서 한 번씩만 알린다")
    void resumesAfterFailure() {
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START);
        addHolders("001", 2_000);

        withAlerts(failingAfter(1_500), databaseTime).execute();

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 RUNNING U01000");
        assertThat(fixture.count("closure_notice_sent")).isEqualTo(1_000);
        assertThat(fixture.count("outbox_event")).isEqualTo(1_000);

        requestClosureNotices.execute();

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 DONE U02000");
        assertThat(fixture.count("outbox_event")).isEqualTo(2_000);
        assertThat(fixture.texts("SELECT count(DISTINCT message_key)::text FROM outbox_event"))
                .containsExactly("2000");
    }

    @Test
    @DisplayName("F-BIL-22 E2 한 지자체의 작업이 실패해도 다른 지자체는 계속하고, 실패한 작업은 다음에 이어서 한다")
    void continuesOthersOnFailure() {
        addJob("001", "PAUSED", START);
        fixture.addPass("P1", "U1", "001");
        fixture.addTenant("002", "ENDED");
        addJob("002", "ENDED", START.plusSeconds(1));
        fixture.addPass("P2", "U2", "002");

        // 001은 사본이 없어 실패한다
        requestClosureNotices.execute();
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 RUNNING -", "002 3 DONE U2");

        fixture.addTenant("001", "PAUSED");
        requestClosureNotices.execute();
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 DONE U1", "002 3 DONE U2");
        assertThat(OutboxEvents.all(jdbc)).extracting(Saved::messageKey).containsExactly("U2", "U1");
    }

    @Test
    @DisplayName("F-BIL-22 2단계 한 회차의 시간이 다 되면 새 묶음을 시작하지 않고, 작업마다 한 묶음씩 번갈아 한다")
    void takesTurnsWithinTimeLimit() {
        for (String tenantId : List.of("001", "002")) {
            fixture.addTenant(tenantId, "PAUSED");
            addHolders(tenantId, 1_001);
        }
        addJob("001", "PAUSED", START);
        addJob("002", "PAUSED", START.plusSeconds(1));
        // 시각을 읽을 때마다 7초가 지난다. 7초와 21초에 한 묶음씩 시작하고 35초에 멈춘다
        AtomicInteger reads = new AtomicInteger();

        withAlerts(alerts, () -> START.toInstant().plusSeconds(7L * reads.getAndIncrement()))
                .execute();

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 RUNNING U01000", "002 3 RUNNING U01000");
    }

    @Test
    @DisplayName("F-BIL-22 2단계·E2 먼저 저장한 작업이 회차의 시간을 다 쓰며 계속 실패해도 나중에 저장한 작업이 차례를 받는다")
    void givesTurnBehindFailingJobs() {
        // 001과 002는 사본이 없어 늘 실패한다
        addJob("001", "PAUSED", START);
        addJob("002", "PAUSED", START);
        fixture.addTenant("003", "PAUSED");
        addJob("003", "PAUSED", START.plusSeconds(1));
        fixture.addPass("P3", "U3", "003");
        // 시각을 읽을 때마다 16초가 지나 한 회차에 작업 하나만 시작한다
        AtomicInteger reads = new AtomicInteger();
        RequestClosureNotices slow =
                withAlerts(alerts, () -> START.toInstant().plusSeconds(16L * reads.getAndIncrement()));

        // 순서를 섞으므로 60회차 안에 한 번도 차례가 오지 않을 확률은 약 400억분의 1이다
        for (int round = 0; round < 60 && fixture.count("outbox_event") == 0; round++) {
            slow.execute();
        }

        assertThat(fixture.texts(JOBS)).containsExactly("001 3 RUNNING -", "002 3 RUNNING -", "003 3 DONE U3");
    }

    @Test
    @DisplayName("F-BIL-22 E2·D-BIL-69 다시 활성이 됐으면 남은 회원에게 보내지 않고 끝낸다")
    void stopsWhenResumed() {
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START);
        jdbc.sql("UPDATE closure_notice_job SET last_user_id = 'U1'").update();
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001");

        apply(5, "ACTIVE");
        requestClosureNotices.execute();

        assertThat(OutboxEvents.all(jdbc)).isEmpty();
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 STOPPED U1");
        assertThat(fixture.row("SELECT * FROM closure_notice_job").get("finished_at"))
                .isNotNull();
    }

    @Test
    @DisplayName("F-BIL-22 E2·D-BIL-69 중지 뒤 종료되거나 재개 뒤 다시 중지되면 지난 작업은 멈추고 지금 상태만 알린다")
    void alertsOnlyLatestStatus() {
        fixture.addTenant("001", "ACTIVE");
        fixture.addPass("P1", "U1", "001");

        apply(4, "PAUSED");
        apply(5, "ENDED");
        requestClosureNotices.execute();
        assertThat(causes()).containsExactly("BIL_TENANT_ENDED 001:5:U1");

        apply(6, "PAUSED");
        apply(7, "ACTIVE");
        apply(8, "PAUSED");
        requestClosureNotices.execute();
        assertThat(causes()).containsExactly("BIL_TENANT_ENDED 001:5:U1", "BIL_TENANT_PAUSED 001:8:U1");
        assertThat(fixture.texts(JOBS))
                .containsExactly("001 4 STOPPED -", "001 5 DONE U1", "001 6 STOPPED -", "001 8 DONE U1");
    }

    @Test
    @DisplayName("F-BIL-22 E2·D-BIL-69 작업을 저장한 때부터 72시간(안)이 되면 보내지 않고 끝내고, 적용된 지 오래돼도 늦게 알았으면 알린다")
    void stopsOverdueJob() {
        // 두 지자체 모두 상태는 한 달 전에 적용됐다
        fixture.addTenant("001", "PAUSED");
        addJob("001", "PAUSED", START.minusHours(72));
        fixture.addPass("P1", "U1", "001");
        fixture.addTenant("002", "PAUSED");
        addJob("002", "PAUSED", START.minusHours(72).plusSeconds(1));
        fixture.addPass("P2", "U2", "002");

        requestClosureNotices.execute();

        assertThat(causes()).containsExactly("BIL_TENANT_PAUSED 002:3:U2");
        assertThat(OutboxEvents.all(jdbc).getFirst().payload().get("validUntil").asString())
                .isEqualTo("2026-12-24T09:00:01+09:00");
        assertThat(fixture.texts(JOBS)).containsExactly("001 3 STOPPED -", "002 3 DONE U2");
    }

    private List<String> causes() {
        return OutboxEvents.all(jdbc).stream()
                .map(alert -> alert.payload().get("alertType").asString() + " "
                        + alert.payload().get("causeId").asString())
                .toList();
    }

    private void apply(long appliedNo, String status) {
        applyTenantStatus.execute(TenantStatusUpdate.fromEvent(
                "001",
                "APPLY",
                appliedNo,
                TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")),
                null));
    }

    private void addJob(String tenantId, String status, OffsetDateTime createdAt) {
        jdbc.sql(
                        "INSERT INTO closure_notice_job (tenant_id, applied_no, notice_status, created_at) VALUES (?, 3, ?, ?)")
                .param(tenantId)
                .param(status)
                .param(createdAt)
                .update();
    }

    /** 회원 U00001부터 차례로 쓰지 않은 이용권 한 장씩 */
    private void addHolders(String tenantId, int count) {
        addHolders(jdbc, tenantId, count);
    }

    static void addHolders(JdbcClient jdbc, String tenantId, int count) {
        jdbc.sql("""
                INSERT INTO purchase_order
                    (order_id, user_id, tenant_id, request_key, product_id, product_name, policy_version,
                     confirmed_change_seq, price, ride_minutes, valid_days, refund_window_days, partial_refund,
                     status, requested_at, closed_at)
                SELECT :tenantId || '-O' || n, 'U' || lpad(n::text, 5, '0'), :tenantId, :tenantId || '-K' || n, 'DAY',
                       '1일권', 'P1', 1, 1000, 60, 1, 7, 'NONE', 'COMPLETED', :now, :now
                FROM generate_series(1, :count) AS n
                """)
                .param("tenantId", tenantId)
                .param("count", count)
                .param("now", START)
                .update();
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, order_id, product_name, price, ride_minutes, valid_days,
                     issued_at, status)
                SELECT replace(order_id, '-O', '-P'), user_id, tenant_id, 'PURCHASE', order_id, product_name, price,
                       ride_minutes, valid_days, requested_at, 'ISSUED'
                FROM purchase_order WHERE tenant_id = ?
                """).param(tenantId).update();
    }

    private RequestClosureNotices withAlerts(AlertPort port, DatabaseTime time) {
        return new RequestClosureNotices(
                jobs, sent, snapshots, passes, new ClosureAlertRequester(port), time, transaction);
    }

    /** 정한 건수까지는 진짜로 넣고 그다음부터 실패하는 알림 */
    private AlertPort failingAfter(int count) {
        AtomicInteger requested = new AtomicInteger();
        AlertPort failing = mock();
        doAnswer(call -> {
                    if (requested.incrementAndGet() > count) {
                        throw new IllegalStateException("알림을 넣지 못했습니다");
                    }
                    alerts.requestUserAlert(call.getArgument(0));
                    return null;
                })
                .when(failing)
                .requestUserAlert(any());
        return failing;
    }
}
