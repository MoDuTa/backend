package com.moduta.rental.regional.application.rental;

import static com.moduta.rental.regional.application.rental.RentalFixture.BIKE;
import static com.moduta.rental.regional.application.rental.RentalFixture.KEY;
import static com.moduta.rental.regional.application.rental.RentalFixture.NEW_KEY;
import static com.moduta.rental.regional.application.rental.RentalFixture.USER;
import static com.moduta.rental.regional.application.rental.RentalFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.rental.dto.GetRentalResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.RentalFee;
import com.moduta.rental.regional.domain.report.CorrectionEnd;
import com.moduta.rental.regional.domain.report.CorrectionEnd.Basis;
import com.moduta.rental.regional.domain.report.LastLock;
import com.moduta.rental.regional.domain.report.UserReport;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 진행 중인 대여 001-R1은 08:00에 시작했고 지금은 2026-12-24 09:00이다. */
@CopyTest
class GetRentalTest {

    private static final String RENTAL = "001-R1";
    private static final String OPENED = "{\"purpose\":\"RENT\",\"result\":\"OPEN_CONFIRMED\"}";
    private static final String TEMP_OPENED = "{\"result\":\"OPEN_CONFIRMED\"}";
    private static final String SENSOR_ERROR = "{\"result\":\"SENSOR_ERROR\"}";

    @Autowired
    GetRental getRental;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    RentalFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RentalFixture(jdbc);
        fixture.addBike(BIKE);
    }

    @Test
    @DisplayName("F-RNT-12 끝난 대여의 차수별 요금, 신고와 처리 결과, 마지막 잠금 판정을 준다")
    void getsEndedRental() {
        fixture.addEnded(RENTAL, BIKE, USER, "2026-12-19T14:00:00", "2026-12-19T15:20:00");
        fixture.addFee(RENTAL, 1, 1000);
        fixture.addFee(RENTAL, 2, 500);
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-19T15:25:00");
        fixture.resolveReport("001-P1", "FIXED", "RETURN_FIX", "2026-12-19T16:00:00");
        fixture.addTempLock(KEY, 5, RENTAL, "2026-12-19T14:20:00");
        fixture.addReturnLock(KEY, 9, RENTAL, "2026-12-19T15:20:00");

        GetRentalResult result = getRental.execute(RENTAL);

        assertThat(result.rental().getUsageStatus()).isNull();
        assertThat(result.rental().getLateReturn()).isTrue();
        assertThat(result.rental().isTheftHold()).isFalse();
        assertThat(result.rental().isFeePending()).isFalse();
        assertThat(result.rental().getFeeAmount()).isEqualTo(500);
        assertThat(result.fees()).extracting(RentalFee::amount).containsExactly(1000, 500);
        assertThat(result.fees()).extracting(RentalFee::correctionCause).containsExactly(null, "REPORT_RETURN");
        assertThat(result.reports()).extracting(UserReport::resolution).containsExactly("RETURN_FIX");
        LastLock lastLock = Objects.requireNonNull(result.lastLock());
        assertThat(lastLock.lockedAt()).isAtSameInstantAs(time("2026-12-19T15:20:00"));
        assertThat(lastLock.result()).isEqualTo("RETURNED");
        assertThat(lastLock.stationId()).isEqualTo("001-S2");
        assertThat(lastLock.distanceM()).isEqualTo(12);
        assertThat(result.correctionEnd()).isNull();
    }

    @Test
    @DisplayName("F-RNT-12 진행 중인 대여는 이용 상태가 있고 늦은 반납 표시가 없다. 잠금 판정과 처리 전 신고가 없으면 비운다")
    void getsRidingRental() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");

        GetRentalResult result = getRental.execute(RENTAL);

        assertThat(result.rental().getUsageStatus()).isEqualTo(UsageStatus.RIDING);
        assertThat(result.rental().getLateReturn()).isNull();
        assertThat(result.fees()).isEmpty();
        assertThat(result.reports()).isEmpty();
        assertThat(result.lastLock()).isNull();
        assertThat(result.hasSessionEndEvidence()).isFalse();
        assertThat(result.correctionEnd()).isNull();
    }

    @Test
    @DisplayName("S3 E1 요금 항목이 없어 첫 확정을 미룬 대여는 미확정으로 표시하고 요금을 비운다")
    void marksPendingFee() {
        fixture.addEnded(RENTAL, BIKE, USER, "2026-12-19T14:00:00", "2026-12-19T15:20:00");
        jdbc.sql("UPDATE rental SET is_fee_pending = true").update();

        GetRentalResult result = getRental.execute(RENTAL);

        assertThat(result.rental().isFeePending()).isTrue();
        assertThat(result.rental().getFeeRevision()).isZero();
        assertThat(result.rental().getFeeAmount()).isNull();
        assertThat(result.fees()).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-215 이관 대여는 1년이 지나도 보이고 원본에 없는 값과 신고를 처리할 때 볼 자료를 비운다")
    void getsMigratedRental() {
        fixture.addMigrated("001-M1", USER, "2025-11-20T15:00:00");

        GetRentalResult result = getRental.execute("001-M1");

        assertThat(result.rental().getRentalId()).isEqualTo("001-M1");
        assertThat(result.rental().getFeeAmount()).isEqualTo(1500);
        assertThat(result.rental().getDueAt()).isNull();
        assertThat(result.rental().getLateReturn()).isNull();
        assertThat(result.rental().isTheftHold()).isFalse();
        assertThat(result.rental().isFeePending()).isFalse();
        assertThat(result.fees()).isEmpty();
        assertThat(result.reports()).isEmpty();
        assertThat(result.lastLock()).isNull();
        assertThat(result.hasSessionEndEvidence()).isNull();
        assertThat(result.correctionEnd()).isNull();
    }

    @Test
    @DisplayName("API-RNT-14 그 지자체에 없는 대여 번호면 404로 답한다")
    void rejectsUnknown() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getRental.execute("001-없음"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(RentalErrorCode.RNT_RENTAL_NOT_FOUND);
    }

    @Test
    @DisplayName("F-RNT-12 세션 종료 사건이 있으면 증거가 있다. 번호의 소속이 틀린 사건은 보지 않는다")
    void findsSessionEnd() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.addEvent(KEY, 3, "SESSION_END", RENTAL, "{}", null, "NOT_OWNED");
        assertThat(sessionEnd()).isFalse();

        fixture.addEvent(KEY, 4, "SESSION_END", RENTAL, "{}", null, "RECORDED");
        assertThat(sessionEnd()).isTrue();
    }

    @Test
    @DisplayName("F-RNT-12 시작한 지 90일이 지난 대여는 세션 종료 기록이 없으면 알 수 없음이고, 기록을 남기는 동안은 없음이다")
    void isUnknownAfterRetention() {
        fixture.addEnded(RENTAL, BIKE, USER, "2026-12-19T14:00:00", "2026-12-19T19:00:00");
        clock.moveTo(time("2027-03-19T13:59:59").toZonedDateTime());
        assertThat(sessionEnd()).isFalse();
        clock.moveTo(time("2027-03-19T14:00:00").toZonedDateTime());
        assertThat(sessionEnd()).isNull();

        // 처리 전 신고가 있는 대여의 기록은 지우지 않는다
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-19T19:10:00");
        assertThat(sessionEnd()).isFalse();
        fixture.resolveReport("001-P1", "CLOSED", "NO_FIX", "2027-03-19T14:00:00");
        assertThat(sessionEnd()).isNull();
    }

    @Test
    @DisplayName("D-RNT-110 시작한 지 90일이 지나도 끝나지 않았거나 도난 전환 뒤 7일 안이면 세션 종료 기록이 없음이다")
    void isKnownWhileKept() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-09-01T08:00:00");
        assertThat(sessionEnd()).isFalse();

        fixture.setUsage(BIKE, "IDLE", null);
        jdbc.sql("""
                UPDATE rental SET status = 'ENDED', ended_at = :at, end_reason = 'THEFT_CONVERTED',
                    theft_converted_at = :at, is_late_return = true
                """).param("at", time("2026-12-24T09:00:00")).update();
        clock.moveTo(time("2026-12-31T08:59:59").toZonedDateTime());
        assertThat(sessionEnd()).isFalse();
        // 반납으로 정정되면 전환 시각이 남아도 더는 신고할 수 없다
        jdbc.sql("UPDATE rental SET end_reason = 'RETURNED', return_station_id = '001-S2'")
                .update();
        assertThat(sessionEnd()).isNull();
        jdbc.sql("UPDATE rental SET end_reason = 'THEFT_CONVERTED', return_station_id = NULL")
                .update();
        clock.moveTo(time("2026-12-31T09:00:00").toZonedDateTime());
        assertThat(sessionEnd()).isNull();
    }

    @Test
    @DisplayName("S3 반납 보정: 잠근 뒤에 풀린 기록이 없으면 마지막 잠금 시각이다. 센서 오류와 반영하지 않은 해제 실행은 보지 않는다")
    void ignoresUnconfirmedUnlocks() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.setUsage(BIKE, "TEMP_LOCKED", RENTAL);
        fixture.addEvent(KEY, 2, "UNLOCK_RESULT", RENTAL, OPENED, "2026-12-24T08:00:05");
        fixture.addTempLock(KEY, 5, RENTAL, "2026-12-24T08:20:00");
        fixture.addEvent(KEY, 6, "TEMP_UNLOCK", RENTAL, SENSOR_ERROR, "2026-12-24T08:30:00");
        fixture.addEvent(KEY, 7, "UNLOCK_EXEC", RENTAL, "{\"purpose\":\"TEMP_UNLOCK\"}", null, "RECORDED");
        fixture.addEvent(KEY, 8, "TEMP_UNLOCK", RENTAL, TEMP_OPENED, "2026-12-24T08:31:00", "NOT_OWNED");
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-24T08:50:00");

        assertCorrectionEnd(Basis.LAST_LOCK, "2026-12-24T08:20:00", null);
    }

    @Test
    @DisplayName("R-RNT-04 실행 중 재부팅해 열린 것으로 보고 반영한 해제 실행도 풀린 기록이다")
    void countsAppliedUnlockExecution() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.addTempLock(KEY, 5, RENTAL, "2026-12-24T08:20:00");
        fixture.addEvent(KEY, 7, "UNLOCK_EXEC", RENTAL, "{\"purpose\":\"TEMP_UNLOCK\"}", "2026-12-24T08:30:00");
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-24T08:50:00");

        assertCorrectionEnd(Basis.REPORTED_AT, "2026-12-24T08:50:00", null);
    }

    @Test
    @DisplayName("R-RNT-06 풀린 시각을 계산할 수 없으면 같은 단말의 앞선 사건 가운데 시각을 아는 마지막 사건을 쓴다")
    void usesPreviousEventOfSameDevice() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.addEvent(KEY, 5, "LOCK_RESULT", null, "{}", "2026-12-24T08:52:00");
        fixture.addEvent(KEY, 6, "SESSION_END", null, "{}", null);
        fixture.addEvent(KEY, 7, "TEMP_UNLOCK", RENTAL, TEMP_OPENED, null);
        fixture.addEvent(KEY, 8, "SESSION_END", null, "{}", "2026-12-24T08:58:00");
        fixture.addEvent(NEW_KEY, 1, "SESSION_END", null, "{}", "2026-12-24T08:59:00");
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-24T08:50:00");

        assertCorrectionEnd(Basis.SITE_CHECK, null, "2026-12-24T08:52:00");
    }

    @Test
    @DisplayName("F-RNT-07 E5 허가값으로 임시잠금을 푼 기록도 임시잠금 해제로 보고, 신고 뒤에 풀고 타고 있으면 현장 확인 시각이 필요하다")
    void recognizesTemporaryUnlockByPurpose() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.addTempLock(KEY, 5, RENTAL, "2026-12-24T08:20:00");
        fixture.addReport("001-P1", "UNLOCK_FAIL", "RENTAL", RENTAL, "2026-12-24T08:30:00");
        fixture.addEvent(KEY, 6, "UNLOCK_RESULT", RENTAL, OPENED, "2026-12-24T08:40:00");
        assertCorrectionEnd(Basis.REPORTED_AT, "2026-12-24T08:30:00", null);

        String opened = "{\"purpose\":\"TEMP_UNLOCK\",\"result\":\"OPEN_CONFIRMED\"}";
        fixture.addEvent(KEY, 7, "UNLOCK_RESULT", RENTAL, opened, "2026-12-24T08:41:00");
        assertCorrectionEnd(Basis.SITE_CHECK, null, "2026-12-24T08:41:00");
    }

    @Test
    @DisplayName("D-RNT-175 단말을 바꿨으면 순번이 작아도 새 단말의 잠금이 마지막이고, 그 앞에 풀린 앞 단말의 기록은 보지 않는다")
    void ordersNewDeviceLast() {
        fixture.addRiding(RENTAL, BIKE, USER, "2026-12-24T08:00:00");
        fixture.setUsage(BIKE, "TEMP_LOCKED", RENTAL);
        fixture.addTempLock(KEY, 40, RENTAL, "2026-12-24T08:10:00");
        fixture.addEvent(KEY, 41, "TEMP_UNLOCK", RENTAL, TEMP_OPENED, "2026-12-24T08:15:00");
        fixture.addTempLock(NEW_KEY, 3, RENTAL, "2026-12-24T08:30:00");
        fixture.replaceDevice(BIKE);
        fixture.addReport("001-P1", "RETURN_FAIL", "RENTAL", RENTAL, "2026-12-24T08:50:00");

        assertThat(Objects.requireNonNull(getRental.execute(RENTAL).lastLock()).lockedAt())
                .isAtSameInstantAs(time("2026-12-24T08:30:00"));
        assertCorrectionEnd(Basis.LAST_LOCK, "2026-12-24T08:30:00", null);
    }

    private @Nullable Boolean sessionEnd() {
        return getRental.execute(RENTAL).hasSessionEndEvidence();
    }

    private void assertCorrectionEnd(Basis basis, @Nullable String endedAt, @Nullable String lastUnlockedAt) {
        CorrectionEnd end = Objects.requireNonNull(getRental.execute(RENTAL).correctionEnd());
        assertThat(end.basis()).isEqualTo(basis);
        assertThat(end.endedAt()).isEqualTo(endedAt == null ? null : time(endedAt));
        assertThat(end.lastUnlockedAt()).isEqualTo(lastUnlockedAt == null ? null : time(lastUnlockedAt));
    }
}
