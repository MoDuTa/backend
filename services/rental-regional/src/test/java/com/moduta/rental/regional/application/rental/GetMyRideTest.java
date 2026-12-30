package com.moduta.rental.regional.application.rental;

import static com.moduta.rental.regional.application.rental.RentalFixture.BIKE;
import static com.moduta.rental.regional.application.rental.RentalFixture.OTHER_USER;
import static com.moduta.rental.regional.application.rental.RentalFixture.USER;
import static com.moduta.rental.regional.application.rental.RentalFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.rental.dto.GetMyRideResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.report.UserReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class GetMyRideTest {

    @Autowired
    GetMyRide getMyRide;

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
    @DisplayName("F-RNT-11 3단계 본인의 끝난 대여를 가장 최근 확정 요금, 신고와 처리 결과와 함께 준다")
    void getsEndedRental() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-19T14:00:00", "2026-12-19T15:20:00");
        fixture.addFee("001-R1", 1, 1000);
        fixture.addFee("001-R1", 2, 500);
        fixture.addReport("001-P2", "RETURN_FAIL", "RENTAL", "001-R1", "2026-12-19T15:25:00");
        fixture.resolveReport("001-P2", "FIXED", "RETURN_FIX", "2026-12-19T16:00:00");
        fixture.addReport("001-P1", "UNLOCK_FAIL", "RENT_REQUEST", "001-R1", "2026-12-19T14:05:00");
        fixture.resolveReport("001-P1", "CLOSED", "SYSTEM_CLOSED", "2026-12-19T14:06:00");

        GetMyRideResult ride = getMyRide.execute("001-R1", USER);

        assertThat(ride.getTenantId()).isEqualTo("001");
        assertThat(ride.getBikeNo()).isEqualTo(BIKE);
        assertThat(ride.getStartedAt()).isAtSameInstantAs(time("2026-12-19T14:00:00"));
        assertThat(ride.getEndedAt()).isAtSameInstantAs(time("2026-12-19T15:20:00"));
        assertThat(ride.getRentStationId()).isEqualTo("001-S1");
        assertThat(ride.getReturnStationId()).isEqualTo("001-S2");
        assertThat(ride.getEndReason()).isEqualTo(EndReason.RETURNED);
        assertThat(ride.getFeeAmount()).isEqualTo(500);
        assertThat(ride.getLegacyFeeUnit()).isNull();
        assertThat(ride.getReports()).extracting(UserReport::reportId).containsExactly("001-P1", "001-P2");
        assertThat(ride.getReports()).extracting(UserReport::resolution).containsExactly("SYSTEM_CLOSED", "RETURN_FIX");
    }

    @Test
    @DisplayName("S3 E1 요금을 확정하지 않은 대여는 요금이 비어 있다")
    void leavesPendingFeeEmpty() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-19T14:00:00", "2026-12-19T15:20:00");

        assertThat(getMyRide.execute("001-R1", USER).getFeeAmount()).isNull();
    }

    @Test
    @DisplayName("D-RNT-129 이관 대여는 이력 번호로 조회하고 기존 서비스의 요금을 준다. 신고는 없다")
    void getsMigratedRental() {
        fixture.addMigrated("001-M1", USER, "2026-06-01T10:00:00");

        GetMyRideResult ride = getMyRide.execute("001-M1", USER);

        assertThat(ride.getRideId()).isEqualTo("001-M1");
        assertThat(ride.getFeeAmount()).isEqualTo(1500);
        assertThat(ride.getLegacyFeeUnit()).isEqualTo("KRW");
        assertThat(ride.getReports()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"001-없음", "001-R1", "001-R2", "001-R3", "001-M1"})
    @DisplayName("F-RNT-11 3단계 본인의 대여가 아니거나 아직 끝나지 않았으면 없는 내역으로 답한다")
    void hidesOthers(String rideId) {
        fixture.addEnded("001-R1", BIKE, OTHER_USER, "2026-12-19T14:00:00", "2026-12-19T15:20:00");
        fixture.addEnded("001-R2", BIKE, null, "2026-12-19T14:00:00", "2026-12-19T15:20:00");
        fixture.addRiding("001-R3", BIKE, USER, "2026-12-24T08:30:00");
        fixture.addMigrated("001-M1", OTHER_USER, "2026-06-01T10:00:00");

        assertRejected(rideId, RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"002-R1", "0011-R1", "R1"})
    @DisplayName("D-RNT-164 대여 번호의 앞자리가 이 지자체가 아니면 거절한다")
    void rejectsOtherTenant(String rideId) {
        assertRejected(rideId, RentalErrorCode.RNT_TENANT_MISMATCH);
    }

    @Test
    @DisplayName("F-RNT-11 E3 1년이 지난 대여는 요금이 있어도 없는 내역으로 답한다. 이관 대여도 같다")
    void hidesDetailAfterOneYear() {
        fixture.addEnded("001-R1", BIKE, USER, "2025-12-23T23:00:00", "2025-12-24T00:00:00");
        fixture.addEnded("001-R2", BIKE, USER, "2025-12-23T23:00:00", "2025-12-23T23:59:59");
        fixture.addFee("001-R2", 1, 1000);
        fixture.addMigrated("001-M1", USER, "2025-12-23T23:59:59");

        assertThat(getMyRide.execute("001-R1", USER).getRideId()).isEqualTo("001-R1");
        assertRejected("001-R2", RentalErrorCode.RNT_RIDE_NOT_FOUND);
        assertRejected("001-M1", RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    @Test
    @DisplayName("D-RNT-213 오늘의 1년 전에 같은 날짜가 없으면 그달 말일에 끝난 대여까지 상세를 연다")
    void countsVisibilityFromMonthEnd() {
        clock.moveTo(time("2028-02-29T10:00:00").toZonedDateTime());
        fixture.addMigrated("001-M1", USER, "2027-02-28T00:00:00");
        fixture.addMigrated("001-M2", USER, "2027-02-27T23:59:59");

        assertThat(getMyRide.execute("001-M1", USER).getRideId()).isEqualTo("001-M1");
        assertRejected("001-M2", RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    private void assertRejected(String rideId, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> getMyRide.execute(rideId, USER))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }
}
