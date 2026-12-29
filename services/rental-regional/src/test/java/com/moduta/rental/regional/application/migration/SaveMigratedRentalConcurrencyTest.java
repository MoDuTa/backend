package com.moduta.rental.regional.application.migration;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static com.moduta.rental.regional.application.migration.MigrationTestData.USER;
import static com.moduta.rental.regional.application.migration.MigrationTestData.command;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.rental.EndReason;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class SaveMigratedRentalConcurrencyTest {

    @Autowired
    SaveMigratedRental saveMigratedRental;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void copies() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyStationChange.execute(station("001-S2", 1, "OPERATING"), false);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-35 같은 요청이 함께 와도 한 번만 저장하고 둘 다 같은 이력 번호를 받는다")
    void savesOnce() {
        var outcomes = ConcurrentCalls.twice(() -> saveMigratedRental.execute(command("Q1")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> outcome.value().rental().getHistoryId())
                .containsOnly(
                        fixture.texts("SELECT history_id FROM migrated_rental").getFirst());
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-12")).hasSize(1);
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-157 같은 원본이 두 번호로 함께 와도 하나는 저장, 하나는 연결이다")
    void linksOnce() {
        var outcomes = ConcurrentCalls.together(
                () -> saveMigratedRental.execute(command("Q1")), () -> saveMigratedRental.execute(command("Q2")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> outcome.value().outcome())
                .containsExactlyInAnyOrder(MigrationOutcome.SAVED, MigrationOutcome.LINKED);
        assertThat(fixture.count("migrated_rental")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-35 E1 회원이 다른 두 요청이 같은 번호나 같은 원본으로 함께 오면 하나만 저장하고 다른 하나는 거절한다")
    void rejectsConcurrentConflict() {
        for (List<SaveMigratedRentalCommand> pair : List.of(
                List.of(command("Q1", "R-1", 1000), otherUser("Q1", "R-2")),
                List.of(command("Q3", "R-3", 1000), otherUser("Q4", "R-3")))) {
            var outcomes = ConcurrentCalls.together(
                    () -> saveMigratedRental.execute(pair.getFirst()),
                    () -> saveMigratedRental.execute(pair.getLast()));

            assertThat(outcomes)
                    .extracting(outcome -> outcome.error())
                    .filteredOn(Objects::nonNull)
                    .singleElement()
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
        }
        assertThat(fixture.count("migrated_rental")).isEqualTo(2);
        assertThat(fixture.count("migration_request")).isEqualTo(2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-12")).hasSize(2);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-27·35 저장과 탈퇴 확정이 함께 와도 회원 번호가 남은 이관 대여가 없다")
    void leavesNoUserAfterWithdrawal() {
        var outcomes = ConcurrentCalls.together(() -> saveMigratedRental.execute(command("Q1")), () -> {
            cleanWithdrawnUser.execute(USER, "W1", START);
            return null;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("migrated_rental WHERE user_id IS NOT NULL")).isZero();
        assertThat(fixture.count("migration_request")).isOne();
    }

    private static SaveMigratedRentalCommand otherUser(String reflectRequestId, String legacyRentalId) {
        return SaveMigratedRentalCommand.builder()
                .reflectRequestId(reflectRequestId)
                .userId("0193d4e7-1da0-7fa4-a501-f4c7b1632041")
                .legacyOrgId("SEOUL_BIKE")
                .legacyRentalId(legacyRentalId)
                .bikeNo(BIKE)
                .rentStationId(STATION)
                .returnStationId(STATION)
                .startedAt(START)
                .endedAt(START)
                .endReason(EndReason.RETURNED)
                .build();
    }
}
