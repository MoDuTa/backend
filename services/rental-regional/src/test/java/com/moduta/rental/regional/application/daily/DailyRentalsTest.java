package com.moduta.rental.regional.application.daily;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.daily.dto.CountDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListUnusedFixesResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.DailyCount;
import com.moduta.rental.regional.domain.rental.DailyRental;
import com.moduta.rental.regional.domain.rental.DailyUsage;
import com.moduta.rental.regional.domain.rental.DatePeriod;
import com.moduta.rental.regional.domain.rental.UnusedFix;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 대여는 모두 그 날 14:00에 시작해 15:00까지 타기로 했고 14:40에 001-S2로 반납했다. */
@CopyTest
class DailyRentalsTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final LocalDate DAY = LocalDate.parse("2026-12-18");

    @Autowired
    CountDailyRentals countDailyRentals;

    @Autowired
    ListDailyRentals listDailyRentals;

    @Autowired
    ListUnusedFixes listUnusedFixes;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    @DisplayName("F-RNT-32 건수 대조: 시작 날짜별로 세고 끝난 대여가 없는 날짜도 0으로 준다")
    void counts() {
        addEnded("001-R1", USER, DAY);
        addEnded("001-R2", USER, DAY);
        addEnded("001-R3", USER, DAY.plusDays(2));
        addEnded("001-R4", USER, DAY.plusDays(3));

        CountDailyRentalsResult result = countDailyRentals.execute(new DatePeriod(DAY, DAY.plusDays(2)));

        assertThat(result.getItems())
                .containsExactly(
                        new DailyCount(DAY, 2), new DailyCount(DAY.plusDays(1), 0), new DailyCount(DAY.plusDays(2), 1));
        assertThat(result.getTenantId()).isEqualTo("001");
        assertThat(result.getBaseAt()).isAtSameInstantAs(START);
        assertThat(result.isReconClosed()).isFalse();
        assertThat(result.getReconClosedDate()).isNull();
    }

    @Test
    @DisplayName("F-RNT-32 건수 대조: 처음부터든 뒤에 정정됐든 요금 없이 종료는 빼고, 탈퇴한 회원의 대여는 센다")
    void countsOnlyCharged() {
        addEnded("001-R1", null, DAY);
        addEnded("001-R2", USER, DAY);
        jdbc.sql("UPDATE rental_end_record SET is_first_no_charge = true WHERE rental_id = '001-R2'")
                .update();
        addEnded("001-R3", USER, DAY);
        jdbc.sql("UPDATE rental_end_record SET unused_fixed_on = ? WHERE rental_id = '001-R3'")
                .param(DAY.plusDays(1))
                .update();

        assertThat(countDailyRentals.execute(new DatePeriod(DAY, DAY)).getItems())
                .containsExactly(new DailyCount(DAY, 1));
    }

    @Test
    @DisplayName("API-RNT-40 31일까지 답하고, 32일이거나 앞뒤가 바뀐 범위는 400으로 거절한다")
    void limitsRange() {
        assertThat(countDailyRentals
                        .execute(new DatePeriod(DAY, DAY.plusDays(30)))
                        .getItems())
                .hasSize(31);
        assertRejected(
                () -> countDailyRentals.execute(new DatePeriod(DAY, DAY.plusDays(31))),
                RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(
                () -> countDailyRentals.execute(new DatePeriod(DAY, DAY.minusDays(1))),
                RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-32 다시 집계: 그 날 시작한 대여의 지금 값을 정정 표시 없이 준다")
    void listsRecount() {
        addCorrected("001-R1");
        addEnded("001-R2", USER, DAY.plusDays(1));

        ListDailyRentalsResult result = listDailyRentals.execute(DailyUsage.RECOUNT, DAY, null, 1000);

        assertThat(result.getTotalCount()).isEqualTo(1);
        assertThat(result.getItems()).singleElement().satisfies(rental -> {
            assertCorrectedValues(rental);
            assertThat(rental.isCorrection()).isFalse();
        });
    }

    @Test
    @DisplayName("F-RNT-32 적립 대조, D-RNT-102: 그 날 종료를 기록한 대여를 나중에 정정됐어도 처음 종료 때의 값으로 준다")
    void listsFirstEnd() {
        addCorrected("001-R1");

        // 시작한 날이 아니라 종료를 기록한 날로 찾는다
        assertThat(listDailyRentals
                        .execute(DailyUsage.FIRST_END, DAY, null, 1000)
                        .getItems())
                .isEmpty();
        ListDailyRentalsResult result = listDailyRentals.execute(DailyUsage.FIRST_END, DAY.plusDays(1), null, 1000);

        assertThat(result.getItems()).singleElement().satisfies(rental -> {
            assertThat(rental.getEndReason()).isEqualTo("THEFT_CONVERTED");
            assertThat(rental.getEndedAt()).isAtSameInstantAs(at(DAY, "19:00"));
            assertThat(rental.getReturnStationId()).isNull();
            assertThat(rental.isLateReturn()).isTrue();
            assertThat(rental.isNoCharge()).isFalse();
            assertThat(rental.isCorrection()).isFalse();
            assertThat(rental.getStartedAt()).isAtSameInstantAs(at(DAY, "14:00"));
            assertThat(rental.getDueAt()).isAtSameInstantAs(at(DAY, "15:00"));
            assertThat(rental.getRentStationId()).isEqualTo("001-S1");
        });
    }

    @Test
    @DisplayName("F-RNT-32 정정 재전송 대조: 그 날 정정해 다시 보낸 대여의 지금 값을 정정 표시와 함께 준다")
    void listsCorrected() {
        addCorrected("001-R1");
        addEnded("001-R2", USER, DAY);

        ListDailyRentalsResult result = listDailyRentals.execute(DailyUsage.CORRECTED, DAY.plusDays(2), null, 1000);

        assertThat(result.getTotalCount()).isEqualTo(1);
        assertThat(result.getItems()).singleElement().satisfies(rental -> {
            assertCorrectedValues(rental);
            assertThat(rental.isCorrection()).isTrue();
        });
        assertThat(listDailyRentals.execute(DailyUsage.CORRECTED, DAY, null, 1000))
                .satisfies(empty -> {
                    assertThat(empty.getTotalCount()).isZero();
                    assertThat(empty.getItems()).isEmpty();
                });
    }

    @ParameterizedTest
    @EnumSource(DailyUsage.class)
    @DisplayName("F-RNT-32, D-RNT-222 탈퇴한 회원의 대여가 섞여 있어도 나눠 받은 목록의 수가 전체 건수와 같다")
    void keepsWithdrawnUser(DailyUsage usage) {
        for (int i = 1; i <= 5; i++) {
            addEnded("001-R" + i, i % 2 == 0 ? null : USER, DAY);
        }
        jdbc.sql("UPDATE rental_end_record SET resent_on = started_on").update();

        List<DailyRental> read = new ArrayList<>();
        String cursor = null;
        do {
            ListDailyRentalsResult page = listDailyRentals.execute(usage, DAY, cursor, 2);
            assertThat(page.getTotalCount()).isEqualTo(5);
            read.addAll(page.getItems());
            cursor = page.getNextCursor();
        } while (cursor != null);

        assertThat(read)
                .extracting(DailyRental::getRentalId)
                .containsExactly("001-R1", "001-R2", "001-R3", "001-R4", "001-R5");
        assertThat(read).extracting(DailyRental::getUserId).containsExactly(USER, null, USER, null, USER);
    }

    @Test
    @DisplayName("F-RNT-32 미이용 정정 대조: 그 날 요금 없이 종료로 바꾼 대여의 번호와 원래 시작일을 준다")
    void listsUnusedFixes() {
        for (int i = 1; i <= 3; i++) {
            addEnded("001-R" + i, USER, DAY);
        }
        jdbc.sql("UPDATE rental_end_record SET unused_fixed_on = ? WHERE rental_id <> '001-R2'")
                .param(DAY.plusDays(2))
                .update();
        // 처음부터 요금 없이 종료한 건은 넣지 않는다
        jdbc.sql("UPDATE rental_end_record SET is_first_no_charge = true WHERE rental_id = '001-R2'")
                .update();

        ListUnusedFixesResult first = listUnusedFixes.execute(DAY.plusDays(2), null, 1);
        ListUnusedFixesResult second = listUnusedFixes.execute(DAY.plusDays(2), first.getNextCursor(), 1);

        assertThat(first.getTotalCount()).isEqualTo(2);
        assertThat(first.getItems()).containsExactly(new UnusedFix("001-R1", DAY));
        assertThat(second.getItems()).containsExactly(new UnusedFix("001-R3", DAY));
        assertThat(second.getNextCursor()).isNull();
        assertThat(listUnusedFixes.execute(DAY, null, 1000).getTotalCount()).isZero();
        // 다른 날짜의 커서로는 이어 받지 못한다
        assertRejected(
                () -> listUnusedFixes.execute(DAY, first.getNextCursor(), 1), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-32 대조 마감, D-RNT-144: 정리 완료 시각을 받았으면 모든 쓰임에 마감 표시와 한국 날짜를 담는다")
    void marksReconClosed() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no, cleanup_completed_at)
                VALUES ('ENDED', false, 1, ?, 1, ?)
                """)
                .params(START, OffsetDateTime.parse("2026-12-23T15:00:00Z"))
                .update();
        LocalDate closed = LocalDate.parse("2026-12-24");

        CountDailyRentalsResult counts = countDailyRentals.execute(new DatePeriod(DAY, DAY));
        assertThat(counts.isReconClosed()).isTrue();
        assertThat(counts.getReconClosedDate()).isEqualTo(closed);
        for (DailyUsage usage : DailyUsage.values()) {
            ListDailyRentalsResult rentals = listDailyRentals.execute(usage, DAY, null, 1000);
            assertThat(rentals.isReconClosed()).isTrue();
            assertThat(rentals.getReconClosedDate()).isEqualTo(closed);
        }
        ListUnusedFixesResult fixes = listUnusedFixes.execute(DAY, null, 1000);
        assertThat(fixes.isReconClosed()).isTrue();
        assertThat(fixes.getReconClosedDate()).isEqualTo(closed);
    }

    @Test
    @DisplayName("API-RNT-41 다른 쓰임이나 날짜의 커서는 400으로 거절한다")
    void rejectsCursorOfOtherConditions() {
        addEnded("001-R1", USER, DAY);
        addEnded("001-R2", USER, DAY);
        String cursor =
                listDailyRentals.execute(DailyUsage.RECOUNT, DAY, null, 1).getNextCursor();

        assertThat(cursor).isNotNull();
        assertRejected(
                () -> listDailyRentals.execute(DailyUsage.FIRST_END, DAY, cursor, 1),
                RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(
                () -> listDailyRentals.execute(DailyUsage.RECOUNT, DAY.plusDays(1), cursor, 1),
                RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-32 E1 제한 시간 안에 읽지 못하면 3초가 되기 전에 503으로 답한다")
    void timesOut() throws Exception {
        CountDownLatch isLocked = new CountDownLatch(1);
        CountDownLatch isAnswered = new CountDownLatch(1);
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            Future<?> lock = other.submit(() -> transaction.execute(tx -> {
                jdbc.sql("LOCK TABLE rental_end_record IN ACCESS EXCLUSIVE MODE")
                        .update();
                isLocked.countDown();
                return await(isAnswered);
            }));
            assertThat(isLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Instant startedAt = Instant.now();

            assertRejected(
                    () -> listDailyRentals.execute(DailyUsage.RECOUNT, DAY, null, 1000),
                    RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE);
            assertThat(Duration.between(startedAt, Instant.now())).isLessThan(Duration.ofSeconds(3));
            isAnswered.countDown();
            lock.get(5, TimeUnit.SECONDS);
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 도난 전환으로 끝나 다음 날 기록됐다가, 그다음 날 14:50 반납으로 정정한 대여 */
    private void addCorrected(String rentalId) {
        addEnded(rentalId, USER, DAY);
        jdbc.sql("""
                UPDATE rental_end_record
                SET first_recorded_on = ?, first_ended_at = ?, first_end_reason = 'THEFT_CONVERTED',
                    first_return_station_id = NULL, is_first_late_return = true, resent_on = ?
                WHERE rental_id = ?
                """)
                .params(DAY.plusDays(1), at(DAY, "19:00"), DAY.plusDays(2), rentalId)
                .update();
    }

    private static void assertCorrectedValues(DailyRental rental) {
        assertThat(rental.getEndReason()).isEqualTo("RETURNED");
        assertThat(rental.getEndedAt()).isAtSameInstantAs(at(DAY, "14:40"));
        assertThat(rental.getReturnStationId()).isEqualTo("001-S2");
        assertThat(rental.isLateReturn()).isFalse();
        assertThat(rental.getStartedAt()).isAtSameInstantAs(at(DAY, "14:00"));
    }

    private void addEnded(String rentalId, @Nullable String userId, LocalDate startedOn) {
        jdbc.sql("""
                INSERT INTO rent_request
                    (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                     status, approved_at, decision_basis, decided_at)
                VALUES (:id, :userId, :bikeNo, decode(:key, 'base64'), '001-S1', 'P1', 'PASS', 60, 'CONFIRMED', :start,
                        'DEVICE_EVENT', :start)
                """)
                .param("id", rentalId)
                .param("userId", userId)
                .param("bikeNo", BIKE)
                .param("key", KEY)
                .param("start", at(startedOn, "14:00"))
                .update();
        jdbc.sql("""
                INSERT INTO rental
                    (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id, ended_at,
                     end_reason, return_station_id, is_late_return)
                VALUES (:id, :userId, :bikeNo, 'ENDED', :start, :due, 'PASS', '001-S1', :endedAt, 'RETURNED', '001-S2',
                        false)
                """)
                .param("id", rentalId)
                .param("userId", userId)
                .param("bikeNo", BIKE)
                .param("start", at(startedOn, "14:00"))
                .param("due", at(startedOn, "15:00"))
                .param("endedAt", at(startedOn, "14:40"))
                .update();
        jdbc.sql("""
                INSERT INTO rental_end_record
                    (rental_id, started_on, first_recorded_on, first_ended_at, first_end_reason,
                     first_return_station_id, is_first_late_return, is_first_no_charge)
                VALUES (:id, :startedOn, :startedOn, :endedAt, 'RETURNED', '001-S2', false, false)
                """)
                .param("id", rentalId)
                .param("startedOn", startedOn)
                .param("endedAt", at(startedOn, "14:40"))
                .update();
    }

    private static OffsetDateTime at(LocalDate date, String time) {
        return OffsetDateTime.parse(date + "T" + time + ":00+09:00");
    }

    private static void assertRejected(ThrowingCallable call, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
