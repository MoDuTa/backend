package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeCommand;
import com.moduta.rental.regional.application.field.dto.ApplyCenterIntakeResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyCenterIntakeTest {

    @Autowired
    ApplyCenterIntake applyCenterIntake;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
    }

    @Test
    @DisplayName("F-RNT-24 정비센터 입고: 운송 중인 자전거를 정비 중으로 바꾼다")
    void takesIn() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");

        ApplyCenterIntakeResult result = applyCenterIntake.execute(intake(BIKE, "I1", "C1"));

        assertThat(result).isEqualTo(new ApplyCenterIntakeResult("I1", null, UsageStatus.IN_REPAIR));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IN_REPAIR");
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("cause_type", "CENTER_INTAKE")
                .containsEntry("cause_id", "I1");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-RNT-24 정비센터 입고: 센터에 있는 미배치 자전거는 점검이 걸렸으면 bike가 반영하기 전이나 뒤나 받는다")
    void takesInUnplacedInspection(boolean isAppliedByBike) {
        FieldSetup.place(fixture.jdbc(), "UNPLACED");
        FieldSetup.restrict(fixture.jdbc(), "FIELD_FAULT", 1, isAppliedByBike ? 1 : 0);
        if (isAppliedByBike) {
            FieldSetup.setOperationStatus(fixture.jdbc(), "INSPECTION", true);
        }

        assertThat(applyCenterIntake.execute(intake(BIKE, "I1", "C1")).usageStatus())
                .isEqualTo(UsageStatus.IN_REPAIR);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IDLE", "RIDING", "TEMP_LOCKED", "IN_REPAIR", "UNRECOVERED"})
    @DisplayName("F-RNT-24 E2 운송 중이 아니거나 미배치인데 LTE 이상만 있으면 거절하고 지금 상태를 돌려준다")
    void rejectsState(String status) {
        FieldSetup.place(fixture.jdbc(), status);
        FieldSetup.restrict(fixture.jdbc(), "LTE_FAULT", 1, 0);

        ApplyCenterIntakeResult result = applyCenterIntake.execute(intake(BIKE, "I1", "C1"));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertThat(result.usageStatus()).hasToString(status);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
    }

    @Test
    @DisplayName("F-RNT-24 E1 다른 지자체의 자전거와 사본에 없는 자전거는 거절한다")
    void rejectsUnknownBike() {
        assertThat(applyCenterIntake.execute(intake("002-000001", "I1", "C1")))
                .isEqualTo(new ApplyCenterIntakeResult("I1", RejectCode.NOT_TASK_BIKE, null));
        assertThat(applyCenterIntake.execute(intake("001-000009", "I2", "C1")))
                .isEqualTo(new ApplyCenterIntakeResult("I2", RejectCode.BIKE_NOT_REGISTERED, null));
    }

    @Test
    @DisplayName("F-RNT-24 E5 같은 입고 번호는 처음 결과를 돌려주고, 내용이 다르면 거절한다")
    void returnsFirstResult() {
        FieldSetup.place(fixture.jdbc(), "IN_TRANSIT");
        ApplyCenterIntakeResult first = applyCenterIntake.execute(intake(BIKE, "I1", "C1"));
        FieldSetup.place(fixture.jdbc(), "UNPLACED");

        assertThat(applyCenterIntake.execute(intake(BIKE, "I1", "C1"))).isEqualTo(first);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNPLACED");
        assertThatThrownBy(() -> applyCenterIntake.execute(intake(BIKE, "I1", "C2")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    private static ApplyCenterIntakeCommand intake(String bikeNo, String intakeId, String centerId) {
        return ApplyCenterIntakeCommand.builder()
                .bikeNo(bikeNo)
                .intakeId(intakeId)
                .centerId(centerId)
                .intakeAt(START)
                .build();
    }
}
