package com.moduta.rental.regional.application.bike;

import static com.moduta.rental.regional.application.bike.BikeFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesCommand;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesCommand.ListUnrecoveredBikesCommandBuilder;
import com.moduta.rental.regional.application.bike.dto.ListUnrecoveredBikesResult;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UnrecoveredBike;
import com.moduta.rental.regional.domain.bike.UnrecoveredReason;
import java.time.LocalDate;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@CopyTest
class ListUnrecoveredBikesTest {

    @Autowired
    ListUnrecoveredBikes listUnrecoveredBikes;

    @Autowired
    JdbcClient jdbc;

    BikeFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new BikeFixture(jdbc);
        fixture.addBike("001-000009", "001-S1");
        fixture.addUnrecovered("001-000001", "LOST", "2026-12-18T09:10:00");
        fixture.addUnrecovered("001-000002", "THEFT", "2026-12-20T00:00:00");
        fixture.addUnrecovered("001-000003", "UNLOCK_FAIL", "2026-12-19T23:59:59");
    }

    @Test
    @DisplayName("F-RNT-14 기본: 미회수 자전거만 최근에 미회수가 된 것부터 준다")
    void lists() {
        fixture.addLastSeen("001-000001", "2026-12-17T09:00:00");
        jdbc.sql("""
                UPDATE bike_usage SET lost_cause = 'AUTO', pre_lost_station_id = '001-S1', is_signal_lost = true,
                    is_long_unrecovered = true, recovery_failed_at = ?
                WHERE bike_no = '001-000001'
                """).param(time("2026-12-21T09:00:00")).update();

        List<UnrecoveredBike> bikes = list(command()).items();

        assertThat(bikes)
                .extracting(UnrecoveredBike::getBikeNo)
                .containsExactly("001-000002", "001-000003", "001-000001");
        UnrecoveredBike lost = bikes.getLast();
        assertThat(lost.getUnrecoveredReason()).isEqualTo(UnrecoveredReason.LOST);
        assertThat(lost.getUnrecoveredAt()).isAtSameInstantAs(time("2026-12-18T09:10:00"));
        assertThat(lost.getCauseType()).isEqualTo("AUTO_LOST");
        assertThat(lost.getCauseId()).isEqualTo("C1");
        assertThat(lost.getLostCause()).isEqualTo("AUTO");
        assertThat(lost.getPreLostStationId()).isEqualTo("001-S1");
        assertThat(lost.getLastLatitude()).isEqualTo(37.5665);
        assertThat(lost.getLocatedAt()).isAtSameInstantAs(time("2026-12-17T09:00:00"));
        assertThat(lost.isSignalLost()).isTrue();
        assertThat(lost.isLongUnrecovered()).isTrue();
        assertThat(lost.getRecoveryFailedAt()).isAtSameInstantAs(time("2026-12-21T09:00:00"));
        assertThat(bikes.getFirst().getLastLatitude()).isNull();
    }

    @Test
    @DisplayName("F-RNT-14, D-RNT-223 여러 번 미회수가 된 자전거는 가장 최근 것의 시각과 원인을 준다")
    void usesLatestHistory() {
        fixture.addHistory("001-000001", "UNRECOVERED", "IDLE", null, "FOUND", "2026-12-21T09:00:00");
        fixture.addHistory("001-000001", "IDLE", "UNRECOVERED", "LOST", "NOT_FOUND", "2026-12-22T09:00:00");

        assertThat(list(command()).items()).hasSize(3).first().satisfies(bike -> {
            assertThat(bike.getBikeNo()).isEqualTo("001-000001");
            assertThat(bike.getUnrecoveredAt()).isAtSameInstantAs(time("2026-12-22T09:00:00"));
            assertThat(bike.getCauseType()).isEqualTo("NOT_FOUND");
        });
    }

    @Test
    @DisplayName("API-RNT-17 사유, 장기 미회수, 미회수가 된 한국 날짜로 거른다")
    void filters() {
        jdbc.sql("UPDATE bike_usage SET is_long_unrecovered = true WHERE bike_no = '001-000003'")
                .update();
        LocalDate day = LocalDate.parse("2026-12-19");

        assertThat(ids(command().unrecoveredReason(UnrecoveredReason.THEFT))).containsExactly("001-000002");
        assertThat(ids(command().isLongUnrecovered(true))).containsExactly("001-000003");
        assertThat(ids(command().isLongUnrecovered(false))).containsExactly("001-000002", "001-000001");
        assertThat(ids(command().from(day).to(day))).containsExactly("001-000003");
        assertThat(ids(command().from(day))).containsExactly("001-000002", "001-000003");
        assertThat(ids(command().to(day))).containsExactly("001-000003", "001-000001");
    }

    @Test
    @DisplayName("API-RNT-17 이어 받으면 다음 자전거부터 준다")
    void pages() {
        ListUnrecoveredBikesResult first = list(command().size(2));
        ListUnrecoveredBikesResult second = list(command().size(2).cursor(first.nextCursor()));

        assertThat(first.items()).extracting(UnrecoveredBike::getBikeNo).containsExactly("001-000002", "001-000003");
        assertThat(second.items()).extracting(UnrecoveredBike::getBikeNo).containsExactly("001-000001");
        assertThat(second.nextCursor()).isNull();
    }

    @Test
    @DisplayName("API-RNT-17 앞뒤가 바뀐 기간과 다른 조건의 커서는 400으로 거절한다")
    void rejects() {
        LocalDate day = LocalDate.parse("2026-12-19");
        String cursor = list(command().size(1)).nextCursor();

        assertRejected(() -> list(command().from(day).to(day.minusDays(1))), RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(
                () -> list(command().isLongUnrecovered(true).cursor(cursor)), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private List<String> ids(ListUnrecoveredBikesCommandBuilder command) {
        return list(command).items().stream().map(UnrecoveredBike::getBikeNo).toList();
    }

    private ListUnrecoveredBikesResult list(ListUnrecoveredBikesCommandBuilder command) {
        return listUnrecoveredBikes.execute(command.build());
    }

    private static void assertRejected(ThrowingCallable call, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static ListUnrecoveredBikesCommandBuilder command() {
        return ListUnrecoveredBikesCommand.builder().size(20);
    }
}
