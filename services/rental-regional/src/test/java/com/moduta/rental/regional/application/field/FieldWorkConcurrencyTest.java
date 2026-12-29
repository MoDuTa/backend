package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeCommand;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.application.field.dto.ApplyFieldFaultCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanCommand;
import com.moduta.rental.regional.application.field.dto.ApplyScanResult;
import com.moduta.rental.regional.application.field.dto.ScanType;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.BikeUsageRepository;
import com.moduta.rental.regional.domain.request.RejectCode;
import com.moduta.rental.regional.domain.station.StationStockRepository;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class FieldWorkConcurrencyTest {

    private static final String OTHER_BIKE = "001-000002";

    @Autowired
    ApplyScan applyScan;

    @Autowired
    ApplyFieldFault applyFieldFault;

    @Autowired
    ApplyCenterIntake applyCenterIntake;

    @Autowired
    ApplyRecoveryFailure applyRecoveryFailure;

    @Autowired
    ApplyRepairCompletion applyRepairCompletion;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    BikeUsageRepository usages;

    @Autowired
    StationStockRepository stocks;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E5 같은 스캔이 함께 와도 한 번만 반영하고 둘 다 같은 결과를 받는다")
    void appliesOnce() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes = ConcurrentCalls.twice(() -> applyScan.execute(scan(BIKE, "S1", ScanType.COLLECT)));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes.getFirst().value()).isEqualTo(outcomes.getLast().value());
        assertThat(outcomes.getFirst().value().rejectCode()).isNull();
        assertStock(2, 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E5 사본에 없는 자전거의 같은 입고가 함께 와도 둘 다 처음 거절을 받는다")
    void rejectsUnregisteredOnce() {
        var outcomes = ConcurrentCalls.twice(() -> applyCenterIntake.execute(ApplyCenterIntakeCommand.builder()
                .bikeNo(OTHER_BIKE)
                .intakeId("I1")
                .centerId("C1")
                .intakeAt(START)
                .build()));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> outcome.value())
                .containsOnly(new ApplyCenterIntakeResult("I1", RejectCode.BIKE_NOT_REGISTERED, null));
        assertThat(fixture.count("external_request")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E7 같은 자전거의 다른 스캔이 함께 오면 하나만 반영하고 나머지는 바뀐 상태로 거절한다")
    void appliesOnlyOne() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");

        var outcomes = ConcurrentCalls.together(
                () -> applyScan.execute(scan(BIKE, "S1", ScanType.DOCK)),
                () -> applyScan.execute(scan(BIKE, "S2", ScanType.DOCK)));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().rejectCode())
                .containsExactlyInAnyOrder(null, RejectCode.STATE_MISMATCH);
        assertStock(4, 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E7 센터 하차와 입고가 함께 오면 하나만 반영하고 나머지는 바뀐 상태로 거절한다")
    void appliesUnloadOrIntake() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");

        assertOnlyOne(
                ConcurrentCalls.together(
                        () -> code(applyScan
                                .execute(scan(BIKE, "S1", ScanType.CENTER_UNLOAD))
                                .rejectCode()),
                        () -> code(applyCenterIntake
                                .execute(ApplyCenterIntakeCommand.builder()
                                        .bikeNo(BIKE)
                                        .intakeId("I1")
                                        .centerId("C1")
                                        .intakeAt(START)
                                        .build())
                                .rejectCode())),
                RejectCode.STATE_MISMATCH);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E7 수거와 회수 실패 신고가 함께 오면 하나만 반영하고 재고는 한 번만 줄어든다")
    void appliesCollectOrFailure() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        assertOnlyOne(
                ConcurrentCalls.together(
                        () -> code(applyScan
                                .execute(scan(BIKE, "S1", ScanType.COLLECT))
                                .rejectCode()),
                        () -> code(applyRecoveryFailure
                                .execute(ApplyRecoveryFailureCommand.builder()
                                        .bikeNo(BIKE)
                                        .failureReportId("F1")
                                        .taskId("T1")
                                        .reportedAt(START)
                                        .build())
                                .rejectCode())),
                RejectCode.STATE_MISMATCH);
        assertStock(2, 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-24 E7 같은 자전거의 다른 정비 완료가 함께 오면 하나만 반영하고 나머지는 정비 중이 아니라고 거절한다")
    void appliesOneRepair() {
        FieldSetup.place(fixture.jdbc(), "IN_REPAIR");

        assertOnlyOne(ConcurrentCalls.together(() -> repair("P1"), () -> repair("P2")), RejectCode.NOT_IN_MAINTENANCE);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-24 E2 대여 선점과 수거가 함께 오면 하나만 되고 재고는 한 번만 줄어든다")
    void yieldsToRent() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes = ConcurrentCalls.together(
                () -> applyScan.execute(scan(BIKE, "S1", ScanType.COLLECT)).rejectCode() == null,
                () -> transaction.execute(tx -> occupy()));

        assertThat(outcomes).extracting(outcome -> outcome.value()).containsExactlyInAnyOrder(true, false);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
    }

    @RepeatedTest(20)
    @DisplayName("F-RNT-24 고장 발견과 bike의 점검 전환이 함께 와도 서로 막지 않고 재고는 한 번만 줄어든다")
    void countsOnceWithBikeChange() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        var outcomes = ConcurrentCalls.<Object>together(
                () -> applyFieldFault.execute(ApplyFieldFaultCommand.builder()
                        .bikeNo(BIKE)
                        .scanId("S1")
                        .faultContent("펑크")
                        .foundAt(START)
                        .build()),
                () -> applyBikeChange.execute(bike(BIKE, 2, "INSPECTION")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertStock(2, 1);
    }

    @RepeatedTest(10)
    @DisplayName("D-RNT-195 같은 번호가 다른 자전거로 함께 오면 한 대만 옮기고 다른 쪽은 되돌려 거절한다")
    void appliesOneBike() {
        applyBikeChange.execute(bike(OTHER_BIKE, 1, "ACTIVE"));
        FieldSetup.place(fixture.jdbc(), BIKE, "IDLE", STATION);
        FieldSetup.place(fixture.jdbc(), OTHER_BIKE, "IDLE", STATION);

        var outcomes = ConcurrentCalls.<ApplyScanResult>together(
                () -> applyScan.execute(scan(BIKE, "S1", ScanType.COLLECT)),
                () -> applyScan.execute(scan(OTHER_BIKE, "S1", ScanType.COLLECT)));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> outcome.error() != null)
                .singleElement()
                .satisfies(outcome -> assertThat(((BusinessException) outcome.error()).getErrorCode())
                        .isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
        assertThat(fixture.count("bike_usage WHERE usage_status = 'IN_TRANSIT'"))
                .isOne();
        assertStock(2, 1);
    }

    /** 대여 승인의 선점처럼 이용 정보를 잠근 뒤 대기에서 뺀다. */
    private boolean occupy() {
        if (usages.lockAndFindIdleStation(BIKE).isEmpty()) {
            return false;
        }
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RENT_PENDING', rent_request_id = 'R1' WHERE bike_no = ?")
                .param(BIKE)
                .update();
        return stocks.decreaseIfAvailable(STATION, START).isPresent();
    }

    private String repair(String repairNo) {
        return code(applyRepairCompletion
                .execute(ApplyRepairCompletionCommand.builder()
                        .bikeNo(BIKE)
                        .repairNo(repairNo)
                        .bikeVersion(1)
                        .build())
                .rejectCode());
    }

    private static String code(@Nullable RejectCode rejectCode) {
        return rejectCode == null ? "APPLIED" : rejectCode.name();
    }

    private static void assertOnlyOne(List<ConcurrentCalls.Outcome<String>> outcomes, RejectCode loser) {
        assertThat(outcomes).extracting(outcome -> outcome.value()).containsExactlyInAnyOrder("APPLIED", loser.name());
    }

    private void assertStock(int availableCount, int eventCount) {
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", availableCount);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(eventCount);
    }

    private static ApplyScanCommand scan(String bikeNo, String scanId, ScanType type) {
        return ApplyScanCommand.builder()
                .bikeNo(bikeNo)
                .scanId(scanId)
                .scanType(type)
                .stationId(STATION)
                .scannedAt(START)
                .build();
    }
}
