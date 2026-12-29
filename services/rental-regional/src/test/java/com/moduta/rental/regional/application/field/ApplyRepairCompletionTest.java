package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.reason;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRepairCompletionResult;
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
class ApplyRepairCompletionTest {

    @Autowired
    ApplyRepairCompletion applyRepairCompletion;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 6, "ACTIVE"));
        FieldSetup.place(fixture.jdbc(), "IN_REPAIR");
    }

    @Test
    @DisplayName("F-RNT-24 센터 정비 완료: 정비 중인 자전거를 미배치로 바꾸고 사용 제한을 닫는다. LTE 이상은 남긴다(D-RNT-193)")
    void completes() {
        FieldSetup.restrict(fixture.jdbc(), "FIELD_FAULT", 2, 2);
        FieldSetup.restrict(fixture.jdbc(), "LTE_FAULT", 1, 1);

        ApplyRepairCompletionResult result = applyRepairCompletion.execute(repair(BIKE, "P1", 6));

        assertThat(result).isEqualTo(new ApplyRepairCompletionResult("P1", null, false, UsageStatus.UNPLACED, 6L));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "UNPLACED");
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("cause_type", "REPAIR_DONE")
                .containsEntry("cause_id", "P1");
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'FIELD_FAULT' AND status = 'CLEARED'"
                        + " AND clear_seq IS NULL AND next_send_at IS NULL AND cleared_at IS NOT NULL"))
                .isOne();
        assertThat(fixture.count("usage_restriction WHERE reason_type = 'LTE_FAULT' AND status = 'ACTIVE'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-24 E5 반영한 뒤 응답을 잃어 같은 정비 번호가 다시 오면 처음 결과를 돌려준다. 그사이 바뀐 상태로 판정하지 않는다")
    void returnsFirstResult() {
        ApplyRepairCompletionResult first = applyRepairCompletion.execute(repair(BIKE, "P1", 6));
        FieldSetup.place(fixture.jdbc(), "IDLE");

        assertThat(first.rejectCode()).isNull();
        assertThat(applyRepairCompletion.execute(repair(BIKE, "P1", 6))).isEqualTo(first);
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IDLE");
    }

    @Test
    @DisplayName("F-RNT-24 E4 사본의 버전이 낮으면 '공개키 미반영'으로 거절하고 저장하지 않는다. 사본이 온 뒤 같은 정비 번호로 다시 부르면 반영한다")
    void waitsForCopy() {
        ApplyRepairCompletionResult early = applyRepairCompletion.execute(repair(BIKE, "P1", 7));

        assertThat(early)
                .isEqualTo(
                        new ApplyRepairCompletionResult("P1", RejectCode.KEY_PENDING, true, UsageStatus.IN_REPAIR, 6L));
        assertThat(fixture.count("external_request")).isZero();

        applyBikeChange.execute(bike(BIKE, 7, "ACTIVE"));
        assertThat(applyRepairCompletion.execute(repair(BIKE, "P1", 7)).rejectCode())
                .isNull();
        assertThat(fixture.count("external_request")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FIELD_FAULT", "LTE_FAULT"})
    @DisplayName("F-RNT-24 E4 bike가 반영하지 않은 사용 제한이 있으면 거절하고 저장하지 않는다. 반영된 뒤 다시 부르면 반영한다")
    void waitsForRestriction(String reasonType) {
        FieldSetup.restrict(fixture.jdbc(), reasonType, 1, 0);

        ApplyRepairCompletionResult early = applyRepairCompletion.execute(repair(BIKE, "P1", 6));

        assertThat(early.rejectCode()).isEqualTo(RejectCode.LIMIT_PENDING);
        assertThat(early.isRetryable()).isTrue();
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", "IN_REPAIR");
        assertThat(fixture.count("external_request")).isZero();

        applyBikeChange.execute(bike(BIKE, 7, "INSPECTION", reason(reasonType, null, 1, true)));
        assertThat(applyRepairCompletion.execute(repair(BIKE, "P1", 6)).rejectCode())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IDLE", "RIDING", "IN_TRANSIT", "UNRECOVERED"})
    @DisplayName("F-RNT-24 E2 정비 중이 아니면 확정해 거절한다. 사본의 버전이 낮아도 기다리라고 답하지 않는다")
    void rejectsState(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplyRepairCompletionResult result = applyRepairCompletion.execute(repair(BIKE, "P1", 9));
        FieldSetup.place(fixture.jdbc(), "IN_REPAIR");

        assertThat(result.rejectCode()).isEqualTo(RejectCode.NOT_IN_MAINTENANCE);
        assertThat(result.isRetryable()).isFalse();
        assertThat(result.usageStatus()).hasToString(status);
        assertThat(applyRepairCompletion.execute(repair(BIKE, "P1", 9))).isEqualTo(result);
    }

    @Test
    @DisplayName("F-RNT-24 E10 사본에 없는 자전거면 확정해 거절한다. 같은 정비 번호가 다른 내용으로 와도 거절한다")
    void rejectsUnregistered() {
        ApplyRepairCompletionResult result = applyRepairCompletion.execute(repair("001-000009", "P1", 1));

        assertThat(result)
                .isEqualTo(new ApplyRepairCompletionResult("P1", RejectCode.BIKE_NOT_REGISTERED, false, null, null));
        assertThat(applyRepairCompletion.execute(repair("001-000009", "P1", 1))).isEqualTo(result);
        assertThatThrownBy(() -> applyRepairCompletion.execute(repair("001-000009", "P1", 2)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    private static ApplyRepairCompletionCommand repair(String bikeNo, String repairNo, long bikeVersion) {
        return ApplyRepairCompletionCommand.builder()
                .bikeNo(bikeNo)
                .repairNo(repairNo)
                .bikeVersion(bikeVersion)
                .build();
    }
}
