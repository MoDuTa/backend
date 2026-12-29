package com.moduta.rental.regional.application.migration;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static com.moduta.rental.regional.application.migration.MigrationTestData.USER;
import static com.moduta.rental.regional.application.migration.MigrationTestData.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalResult;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigrationHeldField;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRejectReason;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class SaveMigratedRentalTest {

    @Autowired
    SaveMigratedRental saveMigratedRental;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void copies() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyStationChange.execute(station("001-S2", 1, "OPERATING"), false);
    }

    @Test
    @DisplayName("F-RNT-35 2~4단계 이관 대여를 저장하고 EV-RNT-12만 보내며, 자전거 상태와 재고는 바꾸지 않는다")
    void saves() {
        SaveMigratedRentalResult result = saveMigratedRental.execute(command("Q1"));

        assertThat(result.outcome()).isEqualTo(MigrationOutcome.SAVED);
        MigratedRental rental = result.rental();
        assertThat(rental.getHistoryId()).startsWith("001-").hasSize(40);
        assertThat(rental.getUserId()).isEqualTo(USER);
        assertThat(rental.getSavedAt()).isAtSameInstantAs(START);
        assertThat(fixture.row("SELECT * FROM migrated_rental"))
                .containsEntry("history_id", rental.getHistoryId())
                .containsEntry("user_id", USER)
                .containsEntry("legacy_org_id", "SEOUL_BIKE")
                .containsEntry("legacy_rental_id", "R-2025-000871")
                .containsEntry("bike_no", BIKE)
                .containsEntry("rent_station_id", STATION)
                .containsEntry("return_station_id", "001-S2")
                .containsEntry("end_reason", "RETURNED")
                .containsEntry("legacy_fee", 1000)
                .containsEntry("legacy_fee_unit", "KRW");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-12"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.topic()).isEqualTo("001.rental.migrated-ride-saved");
                    assertThat(event.messageKey()).isEqualTo(USER);
                    assertThat(event.tenantId()).isEqualTo("001");
                    assertThat(event.payload()).isEqualTo(json("""
                    {"historyId":"%s","userId":"%s","bikeNo":"001-000001","rentStationId":"001-S1",
                     "returnStationId":"001-S2","startedAt":"2025-11-02T09:00:00+09:00",
                     "endedAt":"2025-11-02T09:40:00+09:00","endReason":"RETURNED","legacyFee":1000,
                     "legacyFeeUnit":"KRW"}
                    """.formatted(rental.getHistoryId(), USER)));
                });
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .extracting(OutboxEvents.Saved::eventType)
                .doesNotContain("EV-RNT-01", "EV-RNT-02", "EV-RNT-03");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("usage_status", "UNPLACED");
        assertThat(fixture.count("rental")).isZero();
    }

    @Test
    @DisplayName("F-RNT-35 원본에 요금이 없으면 요금과 단위 없이 저장한다")
    void savesWithoutFee() {
        SaveMigratedRentalResult result = saveMigratedRental.execute(command("Q1", "R-1", null));

        assertThat(result.rental().getLegacyFee()).isNull();
        assertThat(result.rental().getLegacyFeeUnit()).isNull();
    }

    @Test
    @DisplayName("F-RNT-35 같은 번호와 같은 내용이 다시 오면 처음 결과를 돌려주고 다시 저장하거나 보내지 않는다")
    void repeatsFirstResult() {
        SaveMigratedRentalResult first = saveMigratedRental.execute(command("Q1"));
        clock.advance(Duration.ofDays(1));

        SaveMigratedRentalResult again = saveMigratedRental.execute(command("Q1"));

        assertThat(again).usingRecursiveComparison().isEqualTo(first);
        assertStoredOnce(1);
    }

    @Test
    @DisplayName("D-RNT-147·157 다른 번호로 온 같은 원본은 처음 건에 연결하고, 그 번호로 다시 와도 같은 결과다")
    void linksSameOrigin() {
        SaveMigratedRentalResult first = saveMigratedRental.execute(command("Q1"));

        SaveMigratedRentalResult linked = saveMigratedRental.execute(command("Q2"));
        SaveMigratedRentalResult again = saveMigratedRental.execute(command("Q2"));

        assertThat(linked.outcome()).isEqualTo(MigrationOutcome.LINKED);
        assertThat(linked.rental()).usingRecursiveComparison().isEqualTo(first.rental());
        assertThat(again).usingRecursiveComparison().isEqualTo(linked);
        assertStoredOnce(2);
    }

    @Test
    @DisplayName("F-RNT-35 E1 같은 번호나 같은 원본인데 내용이 다르면 거절하고 아무것도 남기지 않는다")
    void rejectsConflict() {
        saveMigratedRental.execute(command("Q1"));

        assertConflict(command("Q1", "R-2025-000871", 2000));
        assertConflict(command("Q1", "R-OTHER", 1000));
        assertConflict(command("Q2", "R-2025-000871", null));

        assertStoredOnce(1);
    }

    @Test
    @DisplayName("F-RNT-35 E3 사본에 없는 자전거와 대여소가 있으면 그 항목을 알리고, 사본이 생긴 뒤 같은 번호로 오면 저장한다")
    void holdsUnknownCopies() {
        fixture.jdbc()
                .sql("DELETE FROM station_copy WHERE station_id = '001-S2'")
                .update();
        SaveMigratedRentalCommand unknownBike = SaveMigratedRentalCommand.builder()
                .reflectRequestId("Q1")
                .userId(USER)
                .legacyOrgId("SEOUL_BIKE")
                .legacyRentalId("R-1")
                .bikeNo("001-999999")
                .rentStationId("001-S9")
                .returnStationId("001-S2")
                .startedAt(START)
                .endedAt(START)
                .endReason(command("Q1").getEndReason())
                .build();

        SaveMigratedRentalResult held = saveMigratedRental.execute(unknownBike);

        assertThat(held.outcome()).isEqualTo(MigrationOutcome.HELD);
        assertThat(held.heldFields())
                .containsExactly(
                        MigrationHeldField.BIKE, MigrationHeldField.RENT_STATION, MigrationHeldField.RETURN_STATION);
        assertThat(held.rental()).isNull();
        assertThat(fixture.count("migration_request")).isZero();
        assertThat(saveMigratedRental.execute(command("Q1")).heldFields())
                .containsExactly(MigrationHeldField.RETURN_STATION);

        applyStationChange.execute(station("001-S2", 1, "CLOSED"), false);
        assertThat(saveMigratedRental.execute(command("Q1")).outcome()).isEqualTo(MigrationOutcome.SAVED);
    }

    @Test
    @DisplayName("D-RNT-158 탈퇴가 확정된 회원이면 번호와 사유만 남기고 거절하며, 다시 와도 같은 거절이다")
    void rejectsWithdrawn() {
        cleanWithdrawnUser.execute(USER, "W1", START);

        Stream.of(1, 2)
                .map(attempt -> saveMigratedRental.execute(command("Q1")))
                .forEach(result -> {
                    assertThat(result.outcome()).isEqualTo(MigrationOutcome.REJECTED);
                    assertThat(result.rejectReason()).isEqualTo(MigrationRejectReason.WITHDRAWN);
                    assertThat(result.rental()).isNull();
                });

        assertThat(fixture.count("migrated_rental")).isZero();
        assertThat(fixture.row("SELECT * FROM migration_request"))
                .containsEntry("outcome", "REJECTED")
                .containsEntry("history_id", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-12")).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-147 저장한 뒤 탈퇴가 확정돼도 같은 요청에는 처음 결과를 돌려주고, 지운 회원 번호를 되살리지 않는다")
    void repeatsAfterWithdrawal() {
        SaveMigratedRentalResult first = saveMigratedRental.execute(command("Q1"));
        cleanWithdrawnUser.execute(USER, "W1", START);

        assertThat(saveMigratedRental.execute(command("Q1")))
                .usingRecursiveComparison()
                .isEqualTo(first);
        assertThat(saveMigratedRental.execute(command("Q2")).outcome()).isEqualTo(MigrationOutcome.LINKED);

        assertThat(fixture.row("SELECT * FROM migrated_rental")).containsEntry("user_id", null);
        assertStoredOnce(2);
    }

    private void assertConflict(SaveMigratedRentalCommand command) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> saveMigratedRental.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    private void assertStoredOnce(int requestCount) {
        assertThat(fixture.count("migrated_rental")).isOne();
        assertThat(fixture.count("migration_request")).isEqualTo(requestCount);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-12")).hasSize(1);
    }
}
