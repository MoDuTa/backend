package com.moduta.rental.regional.application.migration;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static com.moduta.rental.regional.application.migration.MigrationTestData.USER;
import static com.moduta.rental.regional.application.migration.MigrationTestData.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.migration.dto.MigrationResult;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRejectReason;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class FindMigrationResultsTest {

    @Autowired
    FindMigrationResults findMigrationResults;

    @Autowired
    SaveMigratedRental saveMigratedRental;

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Test
    @DisplayName("F-RNT-35 저장 결과 조회: 저장, 연결, 탈퇴 거절, 보류와 받은 적 없는 번호를 물은 순서대로 답한다")
    void findsResults() {
        // 사본이 없어 보류된 건은 결과가 남지 않는다
        saveMigratedRental.execute(command("HELD"));
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyStationChange.execute(station("001-S2", 1, "OPERATING"), false);
        String historyId = saveMigratedRental.execute(command("Q1")).rental().getHistoryId();
        saveMigratedRental.execute(command("Q2"));

        List<MigrationResult> before = findMigrationResults.execute(List.of("Q2", "HELD", "Q1"));

        assertThat(before)
                .extracting(MigrationResult::outcome)
                .containsExactly(MigrationOutcome.LINKED, MigrationOutcome.NONE, MigrationOutcome.SAVED);
        assertThat(before).extracting(MigrationResult::firstReflectRequestId).containsExactly("Q1", null, null);
        assertThat(before.getFirst().rental().getHistoryId()).isEqualTo(historyId);
        assertThat(before.getLast().rental())
                .usingRecursiveComparison()
                .isEqualTo(before.getFirst().rental());
        assertThat(before.getLast().rental().getUserId()).isEqualTo(USER);

        cleanWithdrawnUser.execute(USER, "W1", START);
        saveMigratedRental.execute(command("Q3", "R-3", null));
        List<MigrationResult> after = findMigrationResults.execute(List.of("Q1", "Q3"));

        // 탈퇴로 연결을 끊은 뒤에는 회원 번호 없이 답한다
        assertThat(after.getFirst().rental().getHistoryId()).isEqualTo(historyId);
        assertThat(after.getFirst().rental().getUserId()).isNull();
        assertThat(after.getLast().outcome()).isEqualTo(MigrationOutcome.REJECTED);
        assertThat(after.getLast().rejectReason()).isEqualTo(MigrationRejectReason.WITHDRAWN);
        assertThat(after.getLast().rental()).isNull();
    }

    @Test
    @DisplayName("API-RNT-45 번호는 100개까지 받고 넘으면 거절한다")
    void limitsItems() {
        List<String> ids = IntStream.rangeClosed(1, 101).mapToObj(i -> "Q" + i).toList();

        assertThat(findMigrationResults.execute(ids.subList(0, 100))).hasSize(100);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> findMigrationResults.execute(ids))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TOO_MANY_ITEMS));
    }
}
