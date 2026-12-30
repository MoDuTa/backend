package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.GetPreservedRentalResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.RideFeeRevision;
import com.moduta.rental.central.domain.history.RideReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class GetPreservedRentalTest {

    @Autowired
    GetPreservedRental getPreservedRental;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.addRide("001-M1", USER, "2020-12-20T10:00:00");
        fixture.makeMigrated("001-M1", 1000);
        fixture.addRide("002-R2", USER, "2026-12-20T10:00:00");
        fixture.preserve("001-R1", "001-M1", "002-R2");
        fixture.addRide("001-R3", USER, "2026-12-20T10:00:00");
    }

    @Test
    @DisplayName("F-RNT-12 보존본의 상세에 차수별 요금과 신고 결과, 늦은 반납 표시를 붙인다(D-RNT-214)")
    void getsWithFeesAndReports() {
        fixture.switchToCentral(TENANT);
        fixture.addFeeRevision("001-R1", 2, 500, "REPORT_RETURN");
        fixture.addFeeRevision("001-R1", 1, 1000, null);
        fixture.addReport("001-R1", "001-P1", "2026-12-20T09:55:00");

        GetPreservedRentalResult result = get("001-R1");

        assertThat(result.ride().getUserMasked()).isEqualTo("0193****2040");
        assertThat(result.ride().getDueAt()).isAtSameInstantAs(time("2026-12-20T09:40:00"));
        assertThat(result.ride().getLateReturn()).isTrue();
        assertThat(result.fees()).extracting(RideFeeRevision::revision).containsExactly(1, 2);
        assertThat(result.fees()).extracting(RideFeeRevision::correctionCause).containsExactly(null, "REPORT_RETURN");
        assertThat(result.reports()).extracting(RideReport::reportId).containsExactly("001-P1");
    }

    @Test
    @DisplayName("F-RNT-12 이관 대여는 1년이 지나도 보이고 반납 예정 시각, 늦은 반납 표시, 요금 이력, 신고가 없다")
    void getsMigrated() {
        fixture.switchToCentral(TENANT);

        GetPreservedRentalResult result = get("001-M1");

        assertThat(result.ride().getFeeAmount()).isEqualTo(1000);
        assertThat(result.ride().getFeeRevision()).isZero();
        assertThat(result.ride().getDueAt()).isNull();
        assertThat(result.ride().getLateReturn()).isNull();
        assertThat(result.fees()).isEmpty();
        assertThat(result.reports()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"001-R1", "001-없음"})
    @DisplayName("API-RNT-27 조회를 전환하지 않은 지자체면 없는 번호에도 '전환 전'으로 답한다(D-RNT-163)")
    void rejectsBeforeSwitch(String rideId) {
        assertRejected(rideId, RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"001-없음", "001-R3", "002-R2"})
    @DisplayName("API-RNT-27 보존본에 없는 번호와 다른 지자체의 번호는 없는 내역으로 답한다")
    void rejectsUnknown(String rideId) {
        fixture.switchToCentral(TENANT);

        assertRejected(rideId, RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    private void assertRejected(String rideId, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> get(rideId))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private GetPreservedRentalResult get(String rideId) {
        return getPreservedRental.execute(new TenantId(TENANT), rideId);
    }
}
