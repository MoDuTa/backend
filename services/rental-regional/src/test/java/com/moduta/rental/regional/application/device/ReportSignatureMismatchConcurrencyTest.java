package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.device.MismatchReports.report;
import static com.moduta.rental.regional.application.device.MismatchReports.signedBy;
import static com.moduta.rental.regional.application.rent.RentScenario.OTHER_USER;
import static com.moduta.rental.regional.application.rent.RentScenario.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.bike.BikeLocks;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.dto.ReportSignatureMismatchResult;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageRestrictionRepository;
import com.moduta.rental.regional.domain.permit.SignedText;
import com.moduta.rental.regional.domain.rent.RentTicketRepository;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RNT-17이 다른 이용자의 보고, 같은 이용자의 다른 보고, 탈퇴 확정, 정비 완료와 겹치는 경우. */
@RentTest
class ReportSignatureMismatchConcurrencyTest {

    private static final String BIKE_2 = "001-000002";
    private static final String BIKE_3 = "001-000003";

    @Autowired
    ReportSignatureMismatch reportSignatureMismatch;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    UsageRestrictionRepository restrictions;

    @Autowired
    RentTicketRepository tickets;

    @Autowired
    BikeLocks bikes;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RentScenario rents;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    MismatchReports reports;
    SignedText wrong;

    @BeforeEach
    void prepare() {
        reports = new MismatchReports(tickets);
        rents.prepare();
        wrong = signedBy(TestDevice.on(BIKE));
    }

    @Test
    @DisplayName("F-RNT-17 4단계, D-RNT-140 두 이용자의 보고가 함께 와도 지정, 재고 감소, 이벤트는 한 번이다")
    void assignsOnce() {
        String first = reports.ticket(USER, BIKE, START);
        String second = reports.ticket(OTHER_USER, BIKE, START);

        assertNoErrors(overlap(
                () -> reportSignatureMismatch.execute(report(USER, BIKE, first, wrong)),
                () -> reportSignatureMismatch.execute(report(OTHER_USER, BIKE, second, wrong))));

        assertThat(fixture.row("SELECT * FROM usage_restriction"))
                .containsEntry("reason_type", "BAD_SIGNATURE")
                .containsEntry("set_seq", 1L);
        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", 0)
                .containsEntry("stock_seq", 2L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-17 E7 같은 대여 요청의 보고가 함께 와도 한 건만 저장하고 같은 결과를 준다")
    void storesOnce() {
        String id = reports.ticket(USER, BIKE, START);

        List<Outcome<ReportSignatureMismatchResult>> outcomes = overlap(
                () -> reportSignatureMismatch.execute(report(USER, BIKE, id, wrong)),
                () -> reportSignatureMismatch.execute(report(USER, BIKE, id, wrong)));

        assertNoErrors(outcomes);
        assertThat(outcomes.get(0).value()).isEqualTo(outcomes.get(1).value());
        assertThat(fixture.count("signature_mismatch_report")).isOne();
    }

    @Test
    @DisplayName("F-RNT-17 E4, D-RNT-86 한 이용자가 2대째와 3대째를 함께 보고해도 하나만 센다")
    void countsTwoBikesOnly() {
        applyBikeChange.execute(TestDevice.on(BIKE_2).asset(1));
        applyBikeChange.execute(TestDevice.on(BIKE_3).asset(1));
        reportSignatureMismatch.execute(report(USER, BIKE, reports.ticket(USER, BIKE, START), wrong));
        String second = reports.ticket(USER, BIKE_2, START);
        String third = reports.ticket(USER, BIKE_3, START);

        assertNoErrors(overlap(
                () -> reportSignatureMismatch.execute(report(USER, BIKE_2, second, wrong)),
                () -> reportSignatureMismatch.execute(report(USER, BIKE_3, third, wrong))));

        assertThat(fixture.count("signature_mismatch_report WHERE is_counted")).isEqualTo(2);
        assertThat(fixture.count("anomaly WHERE anomaly_type = 'SIGNATURE_REPEAT'"))
                .isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-17, F-RNT-27 탈퇴 확정과 함께 와도 보고에 회원 번호가 남지 않는다")
    void leavesNoUser() {
        String id = reports.ticket(USER, BIKE, START);

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    reportSignatureMismatch.execute(report(USER, BIKE, id, wrong));
                    return true;
                },
                () -> {
                    cleanWithdrawnUser.execute(USER, "W1", START);
                    return true;
                });

        assertThat(outcomes.get(1).error()).isNull();
        Throwable error = outcomes.get(0).error();
        if (error != null) {
            assertThat(error)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_NOT_OWNER));
        }
        assertThat(fixture.count("signature_mismatch_report WHERE user_id IS NOT NULL"))
                .isZero();
    }

    @Test
    @DisplayName("F-RNT-17 E6 보고가 자전거를 기다리는 사이 정비가 끝나 지정이 풀리면 그 보고는 세지 않는다")
    void rechecksAfterRepair() {
        reportSignatureMismatch.execute(report(USER, BIKE, reports.ticket(USER, BIKE, START), wrong));
        reportSignatureMismatch.execute(report(OTHER_USER, BIKE, reports.ticket(OTHER_USER, BIKE, START), wrong));
        String waiting = reports.ticket(USER, BIKE, START.plusMinutes(1));
        clock.advance(Duration.ofMinutes(2));

        List<Outcome<Boolean>> outcomes = overlap(
                () -> {
                    assertThat(bikes.lock(BIKE)).isPresent();
                    restrictions.closeByRepair(BIKE, START.plusMinutes(2));
                    return true;
                },
                () -> reportSignatureMismatch
                        .execute(report(USER, BIKE, waiting, wrong))
                        .isCounted());

        assertNoErrors(outcomes);
        assertThat(outcomes.get(1).value()).isFalse();
        assertThat(fixture.count("usage_restriction WHERE status = 'ACTIVE'")).isZero();
    }

    /** {@code first}를 커밋하기 전에 {@code second}를 시작해 잠금을 기다리게 한다. 기다리지 않고 지나가면 실패한다. */
    private <V> List<Outcome<V>> overlap(Supplier<V> first, Supplier<V> second) {
        CountDownLatch isDone = new CountDownLatch(1);
        return ConcurrentCalls.together(
                () -> transaction.execute(status -> {
                    V value = first.get();
                    isDone.countDown();
                    await().pollInSameThread()
                            .atMost(Duration.ofSeconds(5))
                            .until(() -> fixture.count(
                                            "pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))")
                                    > 0);
                    return value;
                }),
                () -> {
                    isDone.await();
                    return second.get();
                });
    }

    private static <V> void assertNoErrors(List<Outcome<V>> outcomes) {
        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
    }
}
