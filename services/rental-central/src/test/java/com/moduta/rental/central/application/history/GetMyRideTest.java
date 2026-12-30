package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.GetMyRideResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.RideReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class GetMyRideTest {

    @Autowired
    GetMyRide getMyRide;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.addRide("001-R2", OTHER_USER, "2026-12-20T10:00:00");
        fixture.addRide("001-R3", USER, "2025-12-28T23:59:59");
        fixture.addRide("001-R4", null, "2026-12-20T10:00:00");
        fixture.preserve("001-R1", "001-R2", "001-R3", "001-R4");
        // 전환했지만 상세를 넘겨받지 않은 대여
        fixture.addRide("001-R5", USER, "2026-12-20T10:00:00");
        fixture.addRide("002-R6", USER, "2026-12-20T10:00:00");
        fixture.preserve("002-R6");
    }

    @Test
    @DisplayName("F-RNT-11 3단계 조회를 전환한 지자체의 상세를 신고 결과, 대여소 이름과 함께 준다")
    void getsPreservedDetail() {
        fixture.switchToCentral(TENANT);
        fixture.addReport("001-R1", "001-P2", "2026-12-20T09:50:00");
        fixture.addReport("001-R1", "001-P1", "2026-12-20T09:55:00");
        fixture.addReport("001-R2", "001-P3", "2026-12-20T09:55:00");

        GetMyRideResult result = get(TENANT, "001-R1");

        assertThat(result.ride().getRideId()).isEqualTo("001-R1");
        assertThat(result.ride().getRentStationName()).isEqualTo("시청역 1번 출구");
        assertThat(result.ride().getReturnStationName()).isEqualTo("광화문 광장");
        assertThat(result.reports()).extracting(RideReport::reportId).containsExactly("001-P2", "001-P1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"001-R1", "001-R2", "001-R3", "001-없음"})
    @DisplayName("F-RNT-11 E2 조회를 전환하지 않은 지자체면 없는 번호에도 '전환 전'으로 답한다(D-RNT-163)")
    void rejectsBeforeSwitch(String rideId) {
        fixture.switchToCentral(OTHER_TENANT);

        assertRejected(TENANT, rideId, RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
    }

    @Test
    @DisplayName("F-RNT-34 전환을 되돌리면 다시 '전환 전'으로 답한다")
    void rejectsAfterSwitchBack() {
        fixture.switchToCentral(TENANT);
        fixture.switchBack(TENANT);

        assertRejected(TENANT, "001-R1", RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"001-없음", "001-R2", "001-R4", "001-R5", "002-R6"})
    @DisplayName("F-RNT-11 3단계 본인의 대여가 아니거나 넘겨받지 않은 대여, 다른 지자체의 번호면 없는 내역으로 답한다")
    void hidesOthers(String rideId) {
        fixture.switchToCentral(TENANT);

        assertRejected(TENANT, rideId, RentalErrorCode.RNT_RIDE_NOT_FOUND);
    }

    @Test
    @DisplayName("F-RNT-11 E3 1년이 지난 대여는 요금이 있어도 없는 내역으로 답한다")
    void hidesDetailAfterOneYear() {
        fixture.switchToCentral(TENANT);

        assertRejected(TENANT, "001-R3", RentalErrorCode.RNT_RIDE_NOT_FOUND);

        fixture.moveTo("2026-12-28T23:59:59");
        assertThat(get(TENANT, "001-R3").ride().getRideId()).isEqualTo("001-R3");
    }

    private void assertRejected(String tenantId, String rideId, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> get(tenantId, rideId))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private GetMyRideResult get(String tenantId, String rideId) {
        return getMyRide.execute(new TenantId(tenantId), rideId, USER);
    }
}
