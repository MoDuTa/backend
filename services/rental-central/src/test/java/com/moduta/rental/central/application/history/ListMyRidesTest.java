package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.RENT_STATION;
import static com.moduta.rental.central.application.history.HistoryFixture.RETURN_STATION;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static com.moduta.rental.central.application.history.HistoryFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.ListMyRidesCommand;
import com.moduta.rental.central.application.history.dto.ListMyRidesResult;
import com.moduta.rental.central.application.history.dto.MyRideResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.DetailSource;
import com.moduta.rental.central.domain.history.EndReason;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class ListMyRidesTest {

    @Autowired
    ListMyRides listMyRides;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("F-RNT-11 기본: 모든 지자체에서 끝난 본인의 대여만 종료 시각의 역순으로 준다. 요금만 먼저 받은 대여는 주지 않는다")
    void listsMineOnly() {
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.addRide("002-R2", USER, "2026-12-21T10:00:00");
        fixture.addRide("001-R3", OTHER_USER, "2026-12-22T10:00:00");
        fixture.addRide("001-R4", null, "2026-12-22T10:00:00");
        fixture.addFeeOnly("001-R5");

        ListMyRidesResult result = list(null, null);

        assertThat(result.items()).extracting(MyRideResult::getRideId).containsExactly("002-R2", "001-R1");
        MyRideResult ride = result.items().getLast();
        assertThat(ride.getTenantId()).isEqualTo(TENANT);
        assertThat(ride.getBikeNo()).isEqualTo("001-000123");
        assertThat(ride.getStartedAt()).isAtSameInstantAs(time("2026-12-20T09:00:00"));
        assertThat(ride.getEndedAt()).isAtSameInstantAs(time("2026-12-20T10:00:00"));
        assertThat(ride.getRentStationId()).isEqualTo(RENT_STATION);
        assertThat(ride.getReturnStationId()).isEqualTo(RETURN_STATION);
        assertThat(ride.getEndReason()).isEqualTo(EndReason.RETURNED);
        assertThat(ride.getFeeAmount()).isEqualTo(1000);
        assertThat(ride.getLegacyFeeUnit()).isNull();
        assertThat(ride.getDetailSource()).isEqualTo(DetailSource.REGION);
        assertThat(result.nextCursor()).isNull();
    }

    @Test
    @DisplayName("F-RNT-11 입력: 기간을 보내지 않으면 오늘까지 3개월, 끝만 보내면 그날까지 3개월을 준다(D-RNT-213)")
    void usesDefaultPeriod() {
        fixture.addRide("001-R1", USER, "2026-09-29T00:00:00");
        fixture.addRide("001-R2", USER, "2026-09-28T23:59:59");
        fixture.addRide("001-R3", USER, "2026-06-28T00:00:00");

        assertThat(list(null, null).items()).extracting(MyRideResult::getRideId).containsExactly("001-R1");
        assertThat(list(null, "2026-09-28").items())
                .extracting(MyRideResult::getRideId)
                .containsExactly("001-R2", "001-R3");
    }

    @ParameterizedTest
    @CsvSource({"2025-12-29,2026-12-29", "2024-02-29,2025-02-28", "2027-02-28,2028-02-29"})
    @DisplayName("F-RNT-11 입력: 끝 날짜의 1년 전 날짜부터 한 번에 조회한다(D-RNT-213)")
    void acceptsOneYear(String from, String to) {
        assertThat(list(from, to).items()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"2025-12-28,2026-12-29", "2024-02-29,2025-03-01", "2025-12-28,"})
    @DisplayName("F-RNT-11 E1 한 번에 조회하는 기간이 1년을 넘으면 거절한다")
    void rejectsLongPeriod(String from, @Nullable String to) {
        assertRejected(from, to, RentalErrorCode.RNT_PERIOD_TOO_LONG);
    }

    @Test
    @DisplayName("API-RNT-24 끝이 시작보다 앞이면 거절한다")
    void rejectsReversedPeriod() {
        assertRejected("2026-12-20", "2026-12-19", RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected("2026-12-30", null, RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("D-RNT-197 1년 전 날짜에 끝난 대여까지는 모두 보여 주고, 그 앞은 번호와 시각, 요금만 보여 준다")
    void hidesDetailAfterOneYear() {
        fixture.addRide("001-R1", USER, "2025-12-29T00:00:00");
        fixture.addRide("001-R2", USER, "2025-12-28T23:59:59");

        ListMyRidesResult result = list("2025-12-01", "2025-12-31");

        assertThat(result.items()).extracting(MyRideResult::getRideId).containsExactly("001-R1", "001-R2");
        assertThat(result.items().getFirst().getBikeNo()).isNotNull();
        assertThat(result.items().getFirst().getDetailSource()).isEqualTo(DetailSource.REGION);
        MyRideResult old = result.items().getLast();
        assertThat(old.getTenantId()).isEqualTo(TENANT);
        assertThat(old.getStartedAt()).isAtSameInstantAs(time("2025-12-28T22:59:59"));
        assertThat(old.getEndedAt()).isAtSameInstantAs(time("2025-12-28T23:59:59"));
        assertThat(old.getFeeAmount()).isEqualTo(1000);
        assertThat(old.getBikeNo()).isNull();
        assertThat(old.getRentStationId()).isNull();
        assertThat(old.getReturnStationId()).isNull();
        assertThat(old.getEndReason()).isNull();
        assertThat(old.getDetailSource()).isNull();
    }

    @Test
    @DisplayName("D-RNT-213 오늘의 1년 전에 같은 날짜가 없으면 그달 말일까지 모두 보여 준다")
    void countsVisibilityFromMonthEnd() {
        fixture.moveTo("2028-02-29T10:00:00");
        fixture.addRide("001-R1", USER, "2027-02-28T00:00:00");
        fixture.addRide("001-R2", USER, "2027-02-27T23:59:59");

        assertThat(list("2027-02-01", "2027-02-28").items())
                .extracting(MyRideResult::getDetailSource)
                .containsExactly(DetailSource.REGION, null);
    }

    @Test
    @DisplayName("D-RNT-197 1년이 지난 대여는 요금이 1원 이상인 것만 보여 준다. 이관 대여도 같다(D-RNT-129)")
    void showsOnlyChargedAfterOneYear() {
        fixture.addRide("001-R1", USER, "2025-11-01T10:00:00");
        fixture.setFee("001-R1", 2, 1);
        fixture.addRide("001-R2", USER, "2025-11-02T10:00:00");
        fixture.setFee("001-R2", 1, 0);
        fixture.addRide("001-R3", USER, "2025-11-03T10:00:00");
        fixture.setFee("001-R3", null, null);
        fixture.addRide("001-M1", USER, "2025-11-04T10:00:00");
        fixture.makeMigrated("001-M1", 1000);
        fixture.addRide("001-M2", USER, "2025-11-05T10:00:00");
        fixture.makeMigrated("001-M2", 0);

        ListMyRidesResult result = list("2025-11-01", "2025-11-30");

        assertThat(result.items()).extracting(MyRideResult::getRideId).containsExactly("001-M1", "001-R1");
        assertThat(result.items().getFirst().getLegacyFeeUnit()).isEqualTo("KRW");
    }

    @Test
    @DisplayName("D-RNT-197 1년이 지나지 않은 대여는 0원이거나 요금이 없어도 보여 준다")
    void showsFreeRidesWithinOneYear() {
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.setFee("001-R1", 1, 0);
        fixture.addRide("001-R2", USER, "2026-12-21T10:00:00");
        fixture.setFee("001-R2", null, null);

        assertThat(list(null, null).items())
                .extracting(MyRideResult::getFeeAmount)
                .containsExactly(null, 0);
    }

    @Test
    @DisplayName("D-RNT-197 종료 시각부터 5년이 지나면 기록이 남아 있어도 보이지 않는다")
    void hidesAfterFiveYears() {
        fixture.addRide("001-R1", USER, "2021-12-29T10:00:01");
        fixture.addRide("001-R2", USER, "2021-12-29T10:00:00");

        assertThat(list("2021-12-01", "2021-12-31").items())
                .extracting(MyRideResult::getRideId)
                .containsExactly("001-R1");
    }

    @Test
    @DisplayName("API-RNT-24 보이지 않는 대여는 쪽 크기에 들지 않고, 같은 시각에 끝난 대여도 빠지거나 겹치지 않는다")
    void pages() {
        fixture.addRide("001-R1", USER, "2025-11-01T10:00:00");
        fixture.addRide("001-R2", USER, "2025-11-01T10:00:00");
        fixture.addRide("001-R3", USER, "2025-11-02T10:00:00");
        fixture.setFee("001-R3", 1, 0);
        fixture.addRide("001-R4", USER, "2025-11-03T10:00:00");

        ListMyRidesResult first = list("2025-11-01", "2025-11-30", null, 2);
        ListMyRidesResult second = list("2025-11-01", "2025-11-30", first.nextCursor(), 2);

        assertThat(first.items()).extracting(MyRideResult::getRideId).containsExactly("001-R4", "001-R2");
        assertThat(first.size()).isEqualTo(2);
        assertThat(second.items()).extracting(MyRideResult::getRideId).containsExactly("001-R1");
        assertThat(second.nextCursor()).isNull();
    }

    @Test
    @DisplayName("API-RNT-24 기본 기간으로 보다가 자정을 넘겨도 다음 쪽을 읽고, 다른 조건에서 받은 커서는 거절한다")
    void bindsCursorToConditions() {
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.addRide("001-R2", USER, "2026-12-21T10:00:00");
        String cursor = list(null, null, null, 1).nextCursor();
        fixture.moveTo("2026-12-30T00:00:01");

        assertThat(list(null, null, cursor, 1).items())
                .extracting(MyRideResult::getRideId)
                .containsExactly("001-R1");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list("2026-12-01", null, cursor, 1))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-11 3단계 조회를 전환한 지자체의 대여는 상세 조회처가 중앙이고, 되돌리면 지역이다")
    void followsSwitch() {
        fixture.addRide("001-R1", USER, "2026-12-20T10:00:00");
        fixture.addRide("002-R2", USER, "2026-12-19T10:00:00");
        fixture.switchToCentral(TENANT);
        assertThat(list(null, null).items())
                .extracting(MyRideResult::getDetailSource)
                .containsExactly(DetailSource.CENTRAL, DetailSource.REGION);

        fixture.switchBack(TENANT);
        assertThat(list(null, null).items())
                .extracting(MyRideResult::getDetailSource)
                .containsExactly(DetailSource.REGION, DetailSource.REGION);
    }

    private void assertRejected(String from, @Nullable String to, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(from, to))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private ListMyRidesResult list(@Nullable String from, @Nullable String to) {
        return list(from, to, null, 20);
    }

    private ListMyRidesResult list(@Nullable String from, @Nullable String to, @Nullable String cursor, int size) {
        return listMyRides.execute(ListMyRidesCommand.builder()
                .userId(USER)
                .from(from == null ? null : LocalDate.parse(from))
                .to(to == null ? null : LocalDate.parse(to))
                .cursor(cursor)
                .size(size)
                .build());
    }
}
