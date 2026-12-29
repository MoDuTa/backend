package com.moduta.rental.regional.application.rental;

import static com.moduta.rental.regional.application.rental.RentalFixture.BIKE;
import static com.moduta.rental.regional.application.rental.RentalFixture.OTHER_BIKE;
import static com.moduta.rental.regional.application.rental.RentalFixture.OTHER_USER;
import static com.moduta.rental.regional.application.rental.RentalFixture.USER;
import static com.moduta.rental.regional.application.rental.RentalFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.rental.dto.ListRentalsCommand;
import com.moduta.rental.regional.application.rental.dto.ListRentalsCommand.ListRentalsCommandBuilder;
import com.moduta.rental.regional.application.rental.dto.ListRentalsResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 오늘은 2026-12-24다. */
@CopyTest
class ListRentalsTest {

    @Autowired
    ListRentals listRentals;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    RentalFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RentalFixture(jdbc);
        fixture.addBike(BIKE);
        fixture.addBike(OTHER_BIKE);
    }

    @Test
    @DisplayName("F-RNT-12 기본: 끝난 대여와 진행 중인 대여를 시작 시각의 역순으로 주고 이용자는 가린다")
    void listsRentals() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-20T14:00:00", "2026-12-20T15:20:00");
        fixture.addFee("001-R1", 1, 1000);
        fixture.addFee("001-R1", 2, 500);
        fixture.addEnded("001-R2", BIKE, null, "2026-12-21T14:00:00", "2026-12-21T14:30:00");
        fixture.addRiding("001-R3", BIKE, OTHER_USER, "2026-12-24T08:00:00");

        List<RentalRecord> rentals = list(command()).items();

        assertThat(rentals).extracting(RentalRecord::getRentalId).containsExactly("001-R3", "001-R2", "001-R1");
        RentalRecord riding = rentals.getFirst();
        assertThat(riding.getStatus()).isEqualTo(RentalStatus.RIDING);
        assertThat(riding.getUsageStatus()).isEqualTo(UsageStatus.RIDING);
        assertThat(riding.getUserMasked()).isEqualTo("0193****2041");
        assertThat(riding.getDueAt()).isAtSameInstantAs(time("2026-12-24T09:00:00"));
        assertThat(riding.getEndedAt()).isNull();
        assertThat(riding.getEndReason()).isNull();
        assertThat(riding.getFeeRevision()).isZero();
        assertThat(rentals.get(1).getUserMasked()).isNull();
        RentalRecord ended = rentals.getLast();
        assertThat(ended.getStatus()).isEqualTo(RentalStatus.ENDED);
        // 자전거는 지금 다른 대여로 나가 있다
        assertThat(ended.getUsageStatus()).isNull();
        assertThat(ended.getFeeRevision()).isEqualTo(2);
        assertThat(ended.getFeeAmount()).isEqualTo(500);
    }

    @Test
    @DisplayName("API-RNT-13 기간을 보내지 않으면 오늘까지 7일, 끝만 보내면 그날까지 7일이고 한국 날짜로 거른다")
    void usesDefaultPeriod() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-18T00:00:00", "2026-12-18T01:00:00");
        fixture.addEnded("001-R2", BIKE, USER, "2026-12-17T23:59:59", "2026-12-18T01:00:00");

        assertThat(list(command()).items())
                .extracting(RentalRecord::getRentalId)
                .containsExactly("001-R1");
        assertThat(list(command().to(LocalDate.parse("2026-12-17"))).items())
                .extracting(RentalRecord::getRentalId)
                .containsExactly("001-R2");
    }

    @ParameterizedTest
    @CsvSource({
        "OVERDUE,,,,1",
        "RIDING,,,,1",
        ",TEMP_LOCKED,,,1",
        "OVERDUE,,,2026-12-10,1",
        "OVERDUE,,,2026-12-09,0",
        "OVERDUE,,2026-12-11,,0",
        ",,,,0",
        "ENDED,,,,0"
    })
    @DisplayName("API-RNT-13 시작 날짜 없이 진행 중인 대여만 거르면 7일보다 전에 시작한 대여도 준다")
    void findsOldOpenRentals(
            @Nullable RentalStatus status,
            @Nullable UsageStatus usageStatus,
            @Nullable LocalDate from,
            @Nullable LocalDate to,
            int count) {
        fixture.addRiding("001-R1", BIKE, USER, "2026-12-10T14:00:00");
        fixture.setOverdue("001-R1");
        fixture.addRiding("001-R2", OTHER_BIKE, OTHER_USER, "2026-12-10T14:00:00");
        fixture.setUsage(OTHER_BIKE, "TEMP_LOCKED", "001-R2");
        fixture.addMigrated("001-M1", USER, "2026-12-10T15:00:00");

        assertThat(list(command()
                                .status(status)
                                .usageStatus(usageStatus)
                                .from(from)
                                .to(to))
                        .items())
                .hasSize(count);
    }

    @Test
    @DisplayName("D-RNT-215 이관 대여도 끝난 대여로 시작 시각의 순서에 함께 주고, 반납 예정 시각은 비우고 기존 서비스의 요금을 준다")
    void listsMigratedRentals() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-20T14:00:00", "2026-12-20T15:20:00");
        fixture.addMigrated("001-M1", USER, "2026-12-21T15:00:00");
        fixture.addMigrated("001-M2", null, "2026-12-22T15:00:00");
        fixture.addRiding("001-R2", BIKE, OTHER_USER, "2026-12-24T08:00:00");

        List<RentalRecord> rentals = list(command()).items();

        assertThat(rentals)
                .extracting(RentalRecord::getRentalId)
                .containsExactly("001-R2", "001-M2", "001-M1", "001-R1");
        assertThat(rentals.get(1).getUserMasked()).isNull();
        RentalRecord migrated = rentals.get(2);
        assertThat(migrated.getUserMasked()).isEqualTo("0193****2040");
        assertThat(migrated.getStatus()).isEqualTo(RentalStatus.ENDED);
        assertThat(migrated.getUsageStatus()).isNull();
        assertThat(migrated.getStartedAt()).isAtSameInstantAs(time("2026-12-21T14:00:00"));
        assertThat(migrated.getDueAt()).isNull();
        assertThat(migrated.getEndedAt()).isAtSameInstantAs(time("2026-12-21T15:00:00"));
        assertThat(migrated.getRentStationId()).isEqualTo("001-S1");
        assertThat(migrated.getReturnStationId()).isEqualTo("001-S2");
        assertThat(migrated.getEndReason()).isEqualTo(EndReason.RETURNED);
        assertThat(migrated.getFeeRevision()).isZero();
        assertThat(migrated.getFeeAmount()).isEqualTo(1500);
    }

    @ParameterizedTest
    @CsvSource({
        ",,,,1",
        "001-S1,,,,1",
        "001-S2,,,,1",
        "001-S9,,,,0",
        ",RETURNED,,,1",
        ",THEFT_CONVERTED,,,0",
        ",,ENDED,,1",
        ",,RIDING,,0",
        ",,OVERDUE,,0",
        ",,,RIDING,0",
        ",,,TEMP_LOCKED,0"
    })
    @DisplayName("D-RNT-215 이관 대여도 대여소, 종료 사유, 대여 상태로 거르고 진행 중인 대여만 거르면 빠진다")
    void filtersMigratedRentals(
            @Nullable String stationId,
            @Nullable EndReason endReason,
            @Nullable RentalStatus status,
            @Nullable UsageStatus usageStatus,
            int count) {
        fixture.addMigrated("001-M1", USER, "2026-12-21T15:00:00");
        fixture.addMigrated("001-M2", USER, "2026-12-17T15:00:00");

        assertThat(list(command()
                                .stationId(stationId)
                                .endReason(endReason)
                                .status(status)
                                .usageStatus(usageStatus))
                        .items())
                .hasSize(count);
    }

    @Test
    @DisplayName("D-RNT-215 대여와 이관 대여가 같은 시각에 시작했어도 빠지거나 겹치지 않고 다음 쪽으로 이어진다")
    void pagesWithMigratedRentals() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-21T14:00:00", "2026-12-21T15:20:00");
        fixture.addMigrated("001-M1", USER, "2026-12-21T15:00:00");
        fixture.addMigrated("001-S1", USER, "2026-12-21T15:00:00");
        fixture.addMigrated("001-M0", USER, "2026-12-20T15:00:00");

        ListRentalsResult first = list(command().size(2));
        ListRentalsResult second = list(command().size(2).cursor(first.nextCursor()));

        assertThat(first.items()).extracting(RentalRecord::getRentalId).containsExactly("001-S1", "001-R1");
        assertThat(second.items()).extracting(RentalRecord::getRentalId).containsExactly("001-M1", "001-M0");
        assertThat(second.nextCursor()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        ",,,,4",
        "001-S1,,,,4",
        "001-S2,,,,1",
        "001-S9,,,,0",
        ",RETURNED,,,1",
        ",THEFT_CONVERTED,,,1",
        ",,ENDED,,2",
        ",,RIDING,,2",
        ",,OVERDUE,,0",
        ",,,RIDING,1",
        ",,,TEMP_LOCKED,1",
        "001-S2,THEFT_CONVERTED,,,0"
    })
    @DisplayName("F-RNT-12 기본: 대여소, 종료 사유, 대여 상태, 자전거 이용 상태로 거른다")
    void filters(
            @Nullable String stationId,
            @Nullable EndReason endReason,
            @Nullable RentalStatus status,
            @Nullable UsageStatus usageStatus,
            int count) {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-20T14:00:00", "2026-12-20T15:20:00");
        fixture.addEnded("001-R2", BIKE, USER, "2026-12-21T14:00:00", "2026-12-21T19:00:00");
        fixture.convertToTheft("001-R2");
        fixture.addRiding("001-R3", BIKE, USER, "2026-12-24T08:00:00");
        fixture.addRiding("001-R4", OTHER_BIKE, OTHER_USER, "2026-12-24T08:10:00");
        fixture.setUsage(OTHER_BIKE, "TEMP_LOCKED", "001-R4");

        assertThat(list(command()
                                .stationId(stationId)
                                .endReason(endReason)
                                .status(status)
                                .usageStatus(usageStatus))
                        .items())
                .hasSize(count);
    }

    @Test
    @DisplayName("API-RNT-13 같은 시각에 시작한 대여도 빠지거나 겹치지 않고 다음 쪽으로 이어지며, 자정을 넘겨도 이어진다")
    void pages() {
        fixture.addEnded("001-R1", BIKE, USER, "2026-12-20T14:00:00", "2026-12-20T15:20:00");
        fixture.addEnded("001-R2", OTHER_BIKE, OTHER_USER, "2026-12-20T14:00:00", "2026-12-20T15:20:00");
        fixture.addEnded("001-R3", BIKE, USER, "2026-12-21T14:00:00", "2026-12-21T15:20:00");

        ListRentalsResult first = list(command().size(2));
        clock.moveTo(time("2026-12-25T00:00:01").toZonedDateTime());
        ListRentalsResult second = list(command().size(2).cursor(first.nextCursor()));

        assertThat(first.items()).extracting(RentalRecord::getRentalId).containsExactly("001-R3", "001-R2");
        assertThat(second.items()).extracting(RentalRecord::getRentalId).containsExactly("001-R1");
        assertThat(second.nextCursor()).isNull();
        assertRejected(
                command().status(RentalStatus.ENDED).cursor(first.nextCursor()), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-12 E1 다른 지자체의 대여소를 조건으로 주면 거절하고, 번호의 형식이 틀리면 400이다")
    void rejectsOtherTenantStation() {
        assertRejected(command().stationId("002-S1"), RentalErrorCode.RNT_ACCESS_DENIED);
        assertRejected(command().stationId("S1"), RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(command().stationId("001-\0"), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("API-RNT-13 끝이 시작보다 앞이면 거절한다")
    void rejectsReversedPeriod() {
        assertRejected(command().from(LocalDate.parse("2026-12-25")), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @ParameterizedTest
    @EnumSource(
            value = UsageStatus.class,
            names = {"RIDING", "TEMP_LOCKED"},
            mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("API-RNT-13 대여에 묶이지 않는 이용 상태로 거르면 거절한다")
    void rejectsUnrelatedUsageStatus(UsageStatus usageStatus) {
        assertRejected(command().usageStatus(usageStatus), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    private void assertRejected(ListRentalsCommandBuilder command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private static ListRentalsCommandBuilder command() {
        return ListRentalsCommand.builder().size(20);
    }

    private ListRentalsResult list(ListRentalsCommandBuilder command) {
        return listRentals.execute(command.build());
    }
}
