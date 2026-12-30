package com.moduta.rental.regional.application.bike;

import static com.moduta.rental.regional.application.bike.BikeFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.bike.dto.ListBikesResult;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeFilter;
import com.moduta.rental.regional.domain.bike.BikeRecord;
import com.moduta.rental.regional.domain.bike.UnrecoveredReason;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class ListBikesTest {

    private static final BikeFilter ALL = new BikeFilter(null, null, null, null);

    @Autowired
    ListBikes listBikes;

    @Autowired
    JdbcClient jdbc;

    BikeFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new BikeFixture(jdbc);
        fixture.addBike("001-000002", null);
        fixture.addBike("001-000001", "001-S1");
        fixture.addLastSeen("001-000001", "2026-12-24T08:50:00");
        fixture.addUnrecovered("001-000003", "THEFT", "2026-12-20T09:00:00");
        jdbc.sql("UPDATE bike_usage SET is_signal_lost = true, is_long_unrecovered = true WHERE bike_no = '001-000003'")
                .update();
    }

    @Test
    @DisplayName("F-RNT-13 기본: 자전거를 번호 순으로 이용 상태와 마지막 위치와 함께 준다")
    void lists() {
        List<BikeRecord> bikes = listBikes.execute(ALL, null, 20).items();

        assertThat(bikes).extracting(BikeRecord::getBikeNo).containsExactly("001-000001", "001-000002", "001-000003");
        BikeRecord idle = bikes.getFirst();
        assertThat(idle.getUsageStatus()).isEqualTo(UsageStatus.IDLE);
        assertThat(idle.getCurrentStationId()).isEqualTo("001-S1");
        assertThat(idle.getLastLatitude()).isEqualTo(37.5665);
        assertThat(idle.getLastLongitude()).isEqualTo(126.978);
        assertThat(idle.getLocatedAt()).isAtSameInstantAs(time("2026-12-24T08:50:00"));
        assertThat(idle.getLteReceivedAt()).isAtSameInstantAs(time("2026-12-24T08:50:00"));
        assertThat(idle.getUnrecoveredReason()).isNull();
        // 아직 한 번도 위치를 받지 못한 자전거
        assertThat(bikes.get(1).getLastLatitude()).isNull();
        assertThat(bikes.get(1).getLteReceivedAt()).isNull();
        assertThat(bikes.getLast().getUnrecoveredReason()).isEqualTo(UnrecoveredReason.THEFT);
        assertThat(bikes.getLast().isSignalLost()).isTrue();
        assertThat(bikes.getLast().isLongUnrecovered()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "001-000002,,,,001-000002",
        ",001-S1,,,001-000001",
        ",,UNRECOVERED,,001-000003",
        ",,,true,001-000003",
        ",,,false,001-000001;001-000002",
        "001-000002,001-S1,,,",
        "002-000001,,,,"
    })
    @DisplayName("API-RNT-15, F-RNT-13 E1 조건으로 거르고 다른 지자체의 자전거 번호는 결과가 없다")
    void filters(
            @Nullable String bikeNo,
            @Nullable String stationId,
            @Nullable UsageStatus status,
            @Nullable Boolean isSignalLost,
            @Nullable String expected) {
        BikeFilter filter = new BikeFilter(bikeNo, stationId, status, isSignalLost);

        assertThat(listBikes.execute(filter, null, 20).items())
                .extracting(BikeRecord::getBikeNo)
                .containsExactlyElementsOf(expected == null ? List.of() : List.of(expected.split(";")));
    }

    @Test
    @DisplayName("API-RNT-15 bike가 아직 반영하지 않은 지정이 하나라도 있으면 반영 대기로 표시한다")
    void marksPendingRestriction() {
        fixture.addRestriction("001-000001", "FIELD_FAULT", "ACTIVE", 2, 2);
        fixture.addRestriction("001-000001", "BREAKDOWN_REPORT", "ACTIVE", 3, 2);
        fixture.addRestriction("001-000002", "FIELD_FAULT", "ACTIVE", 2, 2);
        // 풀린 지정은 기다리지 않는다
        fixture.addRestriction("001-000003", "FIELD_FAULT", "CLEARED", 2, 0);

        assertThat(listBikes.execute(ALL, null, 20).items())
                .extracting(BikeRecord::isPendingRestriction)
                .containsExactly(true, false, false);
    }

    @Test
    @DisplayName("API-RNT-15 이어 받으면 다음 번호부터 주고, 조건을 바꿔 이어 받으면 400으로 거절한다")
    void pages() {
        ListBikesResult first = listBikes.execute(ALL, null, 2);
        ListBikesResult second = listBikes.execute(ALL, first.nextCursor(), 2);

        assertThat(first.items()).extracting(BikeRecord::getBikeNo).containsExactly("001-000001", "001-000002");
        assertThat(second.items()).extracting(BikeRecord::getBikeNo).containsExactly("001-000003");
        assertThat(second.nextCursor()).isNull();
        // 조건을 바꿔 이어 받지 못한다
        assertRejected(
                () -> listBikes.execute(new BikeFilter(null, null, UsageStatus.IDLE, null), first.nextCursor(), 2),
                RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("R-RNT-13, API-RNT-15 다른 지자체의 대여소는 403, 형식이 틀린 대여소는 400으로 거절한다")
    void rejectsStation() {
        assertRejected(
                () -> listBikes.execute(new BikeFilter(null, "002-S1", null, null), null, 20),
                RentalErrorCode.RNT_ACCESS_DENIED);
        assertRejected(
                () -> listBikes.execute(new BikeFilter(null, "S1", null, null), null, 20),
                RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private static void assertRejected(ThrowingCallable call, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
