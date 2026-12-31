package com.moduta.rental.regional.application.ride;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.rent.RentScenario.BOOT;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.ReceiveDeviceEvents;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-18이 반납, 신고, 탈퇴 확정, 다른 pod와 겹치는 경우. 14:00이 도난 전환 예정이다. */
@RentTest
class ConvertOverdueRentalsConcurrencyTest {

    private static final OffsetDateTime DUE = START.plusHours(1);
    private static final OffsetDateTime THEFT_AT = DUE.plusHours(4);

    @Autowired
    ConvertOverdueRentals convertOverdueRentals;

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    RentalRepository rentals;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;
    String id;

    @BeforeEach
    void ride() {
        device = rents.prepare();
        id = rides.ride(device);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-18, D-RNT-140 두 pod가 함께 돌아도 연체, 도난 전환, 요금, 이벤트, 알림은 한 번이다")
    void runsOnce() {
        clock.moveTo(DUE.toZonedDateTime());
        assertNoErrors(ConcurrentCalls.twice(this::convert));
        clock.moveTo(THEFT_AT.toZonedDateTime());
        assertNoErrors(ConcurrentCalls.twice(this::convert));

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("fee_revision", 1);
        assertThat(rides.alerts()).containsExactly("OVERDUE_STARTED", "THEFT_CONVERTED");
        assertThat(rides.payloads("EV-RNT-02")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-03")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-10")).hasSize(1);
        assertThat(rides.payloads("EV-RNT-11")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-18 E1 도난 전환 전에 잠근 반납이 전환과 함께 와도 어느 쪽이 먼저든 반납으로 끝난다")
    void endsAsReturned() {
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(THEFT_AT.minusSeconds(10).toZonedDateTime());
        ReceiveDeviceMessageCommand locked = device.eventReport(BOOT, rents.elapsed(), rides.locked(2, id));
        clock.moveTo(THEFT_AT.toZonedDateTime());

        assertNoErrors(ConcurrentCalls.together(this::convert, () -> {
            receiveDeviceEvents.execute(locked);
            return true;
        }));

        assertThat(rides.rental(id))
                .containsEntry("status", "ENDED")
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("ended_at", timestamp(THEFT_AT.minusSeconds(10)));
        assertThat(rides.usage())
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", RideScenario.RETURN_STATION);
        assertThat(fixture.count("usage_restriction WHERE status = 'ACTIVE'")).isZero();
        assertThat(fixture.row("SELECT * FROM station_stock WHERE station_id = '001-S2'"))
                .containsEntry("available_count", 1);
    }

    @Test
    @DisplayName("F-RNT-18, NF-RNT-12 전환이 대여를 기다리는 사이 도난 보류가 걸리면 전환하지 않는다")
    void rechecksHold() {
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(THEFT_AT.toZonedDateTime());

        convertWhileLocked(() -> fixture.jdbc()
                .sql("UPDATE rental SET is_theft_hold = true WHERE rental_id = ?")
                .param(id)
                .update());

        assertThat(rides.rental(id)).containsEntry("status", "OVERDUE").containsEntry("ended_at", null);
        assertThat(rides.usage()).containsEntry("usage_status", "RIDING");
        assertThat(rides.alerts()).containsExactly("OVERDUE_STARTED");
    }

    @Test
    @DisplayName("F-RNT-18 3단계, D-RNT-237 예고가 대여를 기다리는 사이 도난 기준이 길어지면 새 예정 시각의 30분 전에 알린다")
    void noticesTheftSoonByChangedPolicy() {
        fixture.jdbc().sql("""
                        UPDATE rental SET policy_version = NULL, charge_unit_minutes = NULL, unit_fee = NULL,
                            grace_minutes = NULL, fee_cap = NULL, theft_hours = NULL
                        """).update();
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(THEFT_AT.minusMinutes(30).toZonedDateTime());

        convertWhileLocked(() ->
                fixture.jdbc().sql("UPDATE policy_copy SET theft_hours = 6").update());
        assertThat(rides.alerts()).containsExactly("OVERDUE_STARTED");

        clock.moveTo(THEFT_AT.plusMinutes(90).toZonedDateTime());
        convertOverdueRentals.execute();
        assertThat(rides.alerts()).containsExactly("OVERDUE_STARTED", "THEFT_SOON");
        assertThat(rides.payloads("EV-RNT-07")
                        .getLast()
                        .get("params")
                        .get("theftConvertAt")
                        .asString())
                .isEqualTo("2026-12-24T16:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-18 전환이 대여를 기다렸으면 종료 시각은 잠근 뒤의 시각이다")
    void endsAtLockedTime() {
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(THEFT_AT.toZonedDateTime());

        convertWhileLocked(() -> clock.advance(Duration.ofSeconds(30)));

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("ended_at", timestamp(THEFT_AT.plusSeconds(30)));
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-18, F-RNT-27 탈퇴 확정과 도난 전환이 함께 와도 서로 막지 않고 회원 번호가 남지 않는다")
    void leavesNoUser() {
        clock.moveTo(DUE.toZonedDateTime());
        convertOverdueRentals.execute();
        clock.moveTo(THEFT_AT.toZonedDateTime());

        assertNoErrors(ConcurrentCalls.together(this::convert, () -> {
            cleanWithdrawnUser.execute(USER, "W1", THEFT_AT);
            return true;
        }));

        assertThat(rides.rental(id))
                .containsEntry("end_reason", "THEFT_CONVERTED")
                .containsEntry("user_id", null);
        assertThat(rides.usage()).containsEntry("usage_status", "UNRECOVERED");
    }

    private boolean convert() {
        convertOverdueRentals.execute();
        return true;
    }

    /** 다른 처리가 대여를 잠그고 {@code change}를 하는 동안 전환이 그 잠금을 기다리게 한다. */
    private void convertWhileLocked(Runnable change) {
        CountDownLatch isLocked = new CountDownLatch(1);
        assertNoErrors(ConcurrentCalls.together(
                () -> transaction.execute(status -> {
                    assertThat(rentals.findForUpdate(id)).isPresent();
                    isLocked.countDown();
                    waitUntilSomeoneIsBlocked();
                    change.run();
                    return true;
                }),
                () -> {
                    isLocked.await();
                    return convert();
                }));
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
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
