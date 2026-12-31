package com.moduta.rental.regional.application.rent;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static com.moduta.rental.regional.application.rent.RentScenario.nonce;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-RNT-19. 09:00에 승인해 09:01이 시도 마감이다. */
@RentTest
class EscalateRentRequestsTest {

    private static final OffsetDateTime ESCALATE_AT = START.plusMinutes(10);
    private static final OffsetDateTime ABANDONED_AT = START.plusSeconds(70);

    @Autowired
    EscalateRentRequests escalateRentRequests;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    RentRequestRepository requests;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    PassPort passes;

    @Autowired
    RentScenario scenario;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void prepare() {
        device = scenario.prepare();
    }

    // ---- 관리자 이관

    @Test
    @DisplayName("F-RNT-19 1~3단계 마지막 허가값 10분 뒤에도 결과를 모르면 상태와 선점은 두고 한 번만 이관하고 알린다")
    void escalates() {
        String id = scenario.approve(device, USER);
        clearEvents();

        runAt(ESCALATE_AT.minusSeconds(1));
        assertThat(scenario.request(id)).containsEntry("escalated_at", null);
        runAt(ESCALATE_AT);
        runAt(ESCALATE_AT.plusMinutes(1));

        assertThat(scenario.request(id))
                .containsEntry("status", "PENDING_UNLOCK")
                .containsEntry("escalated_at", timestamp(ESCALATE_AT));
        assertThat(usageStatus()).isEqualTo("RENT_PENDING");
        assertThat(stock()).isZero();
        assertThat(fixture.count("outbox_event")).isOne();
        JsonNode notice = only("EV-RNT-07");
        assertThat(notice.get("alertType").asString()).isEqualTo("ADMIN_CHECKING");
        assertThat(notice.get("causeId").asString()).isEqualTo(id + ":ADMIN_CHECKING:1");
        assertThat(notice.get("targetUserId").asString()).isEqualTo(USER);
        assertThat(notice.get("priority").asString()).isEqualTo("NORMAL");
        assertThat(notice.get("validUntil").asString()).isEqualTo("2026-12-25T09:10:00+09:00");
        assertThat(notice.get("params").get("rentRequestId").asString()).isEqualTo(id);
        assertThat(notice.get("params").get("bikeNo").asString()).isEqualTo(BIKE);
    }

    @Test
    @DisplayName("F-RNT-19 3단계, D-RNT-199 탈퇴 확정으로 회원 번호를 지운 대여 요청은 알림 없이 이관만 한다")
    void escalatesWithdrawn() {
        String id = scenario.approve(device, USER);
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();
        clearEvents();

        runAt(ESCALATE_AT);

        assertThat(scenario.request(id)).containsEntry("escalated_at", timestamp(ESCALATE_AT));
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-RNT-19 1단계 결과가 정해진 대여 요청은 이관하지 않는다")
    void leavesDecided() {
        String id = scenario.approve(device, USER);
        receiveDeviceEvents.execute(opened(id));
        clearEvents();

        runAt(ESCALATE_AT);

        assertThat(scenario.request(id)).containsEntry("status", "CONFIRMED").containsEntry("escalated_at", null);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    // ---- 허가값이 나가지 않은 대여 요청

    @Test
    @DisplayName("F-RNT-19 4단계 승인 도중 서버가 멈춘 요청은 시도 마감 10초 뒤 실패로 정하고 자전거, 자리, 이용권을 푼다")
    void failsAbandoned() {
        String id = abandon();
        clearEvents();

        runAt(ABANDONED_AT.minusSeconds(1));
        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        runAt(ABANDONED_AT);
        runAt(ABANDONED_AT.plusMinutes(1));

        assertThat(scenario.request(id))
                .containsEntry("status", "FAILED")
                .containsEntry("decision_basis", "NO_PERMIT")
                .containsEntry("fail_reason", "NO_PERMIT")
                .containsEntry("decided_at", timestamp(ABANDONED_AT))
                .containsEntry("escalated_at", null);
        assertThat(usageStatus()).isEqualTo("IDLE");
        assertThat(stock()).isOne();
        assertThat(only("EV-RNT-11").get("releaseReason").asString()).isEqualTo("REQUEST_FAILED");
        assertThat(only("EV-RNT-08").get("rentRequestId").asString()).isEqualTo(id);
        assertThat(events("EV-RNT-07")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-19 4단계, D-RNT-199 회원 번호를 지운 버려진 요청은 자리 해제 없이 자전거와 이용권만 푼다")
    void failsAbandonedWithdrawn() {
        String id = abandon();
        fixture.jdbc().sql("UPDATE rent_request SET user_id = NULL").update();
        clearEvents();

        runAt(ABANDONED_AT);

        assertThat(scenario.request(id)).containsEntry("status", "FAILED");
        assertThat(usageStatus()).isEqualTo("IDLE");
        assertThat(events("EV-RNT-11")).isEmpty();
        assertThat(only("EV-RNT-08").get("userId").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-19 한 대여 요청의 처리가 실패해도 나머지는 처리하고, 실패는 주기 작업의 실패로 남긴다")
    void continuesAfterFailure() {
        String id = abandon();
        String broken = "001-0193d4e7-0000-7fa4-a501-f4c7b1632001";
        // 사본에 없는 자전거라 실패로 정하지 못한다. 시도 마감이 더 일러 먼저 처리된다
        fixture.jdbc().sql("""
                        INSERT INTO rent_request
                            (rent_request_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                             status, approved_at, attempt_deadline_at)
                        SELECT ?, '001-000002', device_key, station_id, policy_version, pass_id, ride_minutes,
                               status, approved_at, attempt_deadline_at - interval '1 second'
                        FROM rent_request
                        """).param(broken).update();
        clock.moveTo(ABANDONED_AT.toZonedDateTime());

        assertThatThrownBy(() -> escalateRentRequests.execute()).isInstanceOf(RuntimeException.class);

        assertThat(scenario.request(broken)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(scenario.request(id)).containsEntry("status", "FAILED");
    }

    @Test
    @DisplayName("F-RNT-19 4단계 허가값을 준 대여 요청은 시도 마감이 지나도 실패로 정하지 않는다")
    void keepsPermitted() {
        String id = scenario.approve(device, USER);

        runAt(ABANDONED_AT.plusMinutes(1));

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(usageStatus()).isEqualTo("RENT_PENDING");
    }

    // ---- 겹침

    @Test
    @DisplayName("F-RNT-19 4단계, D-RNT-111 billing의 답을 기다리는 사이 실패로 정했으면 늦게 끝난 승인은 허가값을 주지 않는다")
    void refusesLatePermit() {
        String id = scenario.issueTicket(USER);
        SignedText response = scenario.response(device, id, 1, nonce(1));
        when(passes.mark(any(), any())).thenAnswer(call -> {
            runAt(ABANDONED_AT);
            return Optional.empty();
        });

        assertThatThrownBy(() -> scenario.approve(USER, id, response))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_ATTEMPT_CLOSED));

        assertThat(scenario.request(id)).containsEntry("status", "FAILED").containsEntry("last_permit_at", null);
        assertThat(usageStatus()).isEqualTo("IDLE");
        assertThat(stock()).isOne();
    }

    @Test
    @DisplayName("F-RNT-19 4단계 실패로 정하려고 대여 요청을 기다리는 사이 허가값이 나가면 실패로 정하지 않는다")
    void rechecksPermit() {
        String id = abandon();
        clock.moveTo(ABANDONED_AT.toZonedDateTime());
        CountDownLatch isLocked = new CountDownLatch(1);

        assertNoErrors(ConcurrentCalls.together(
                () -> transaction.execute(status -> {
                    assertThat(requests.findForUpdate(id)).isPresent();
                    isLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    fixture.jdbc()
                            .sql("UPDATE rent_request SET pass_mark_result = 'MARKED', last_permit_at = ?")
                            .param(ABANDONED_AT)
                            .update();
                    return true;
                }),
                () -> {
                    isLocked.await();
                    return escalate();
                }));

        assertThat(scenario.request(id)).containsEntry("status", "PENDING_UNLOCK");
        assertThat(usageStatus()).isEqualTo("RENT_PENDING");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-19, D-RNT-140 두 pod가 함께 돌아도 이관과 알림은 한 번이다")
    void escalatesOnce() {
        scenario.approve(device, USER);
        clock.moveTo(ESCALATE_AT.toZonedDateTime());

        assertNoErrors(ConcurrentCalls.twice(this::escalate));

        assertThat(events("EV-RNT-07")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-19, D-RNT-140 두 pod가 함께 돌아도 버려진 요청의 실패 확정과 재고 되돌리기는 한 번이다")
    void failsOnce() {
        abandon();
        clearEvents();
        clock.moveTo(ABANDONED_AT.toZonedDateTime());

        assertNoErrors(ConcurrentCalls.twice(this::escalate));

        assertThat(stock()).isOne();
        assertThat(events("EV-RNT-11")).hasSize(1);
        assertThat(events("EV-RNT-08")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-19 이관과 열림 증거가 함께 와도 대여는 확정되고 서로 막지 않는다")
    void confirmsWhileEscalating() {
        String id = scenario.approve(device, USER);
        ReceiveDeviceMessageCommand opened = opened(id);
        clock.moveTo(ESCALATE_AT.toZonedDateTime());

        assertNoErrors(ConcurrentCalls.together(this::escalate, () -> {
            receiveDeviceEvents.execute(opened);
            return true;
        }));

        assertThat(scenario.request(id)).containsEntry("status", "CONFIRMED");
        assertThat(fixture.count("rental")).isOne();
        // 이관이 먼저면 알림이 하나, 확정이 먼저면 이관하지 않아 없다. 늦은 확정 알림은 따로 나간다
        assertThat(events("EV-RNT-07"))
                .filteredOn(notice -> notice.get("alertType").asString().equals("ADMIN_CHECKING"))
                .hasSize(scenario.request(id).get("escalated_at") == null ? 0 : 1);
    }

    /** 선점하고 자리를 잡은 뒤 billing의 답을 기다리다 서버가 멈춘 대여 요청 */
    private String abandon() {
        String id = scenario.issueTicket(USER);
        SignedText response = scenario.response(device, id, 1, nonce(1));
        when(passes.mark(any(), any())).thenThrow(new IllegalStateException("서버가 멈춤"));
        assertThatThrownBy(() -> scenario.approve(USER, id, response)).isInstanceOf(IllegalStateException.class);
        return id;
    }

    private ReceiveDeviceMessageCommand opened(String id) {
        return device.eventReport(BOOT, scenario.elapsed(), scenario.opened(1, id, nonce(1)));
    }

    private void runAt(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
        escalateRentRequests.execute();
    }

    private boolean escalate() {
        escalateRentRequests.execute();
        return true;
    }

    private void clearEvents() {
        fixture.jdbc().sql("DELETE FROM outbox_event").update();
    }

    private String usageStatus() {
        return fixture.texts("SELECT usage_status FROM bike_usage").getFirst();
    }

    private int stock() {
        return fixture.jdbc()
                .sql("SELECT available_count FROM station_stock WHERE station_id = ?")
                .param(STATION)
                .query(Integer.class)
                .single();
    }

    private List<JsonNode> events(String eventType) {
        return OutboxEvents.ofType(fixture.jdbc(), eventType).stream()
                .map(OutboxEvents.Saved::payload)
                .toList();
    }

    private JsonNode only(String eventType) {
        assertThat(events(eventType)).hasSize(1);
        return events(eventType).getFirst();
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        Awaitility.await()
                .pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }

    private static void assertNoErrors(List<ConcurrentCalls.Outcome<Boolean>> outcomes) {
        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
