package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureCommand;
import com.moduta.rental.regional.application.field.dto.ApplyRecoveryFailureResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyRecoveryFailureTest {

    @Autowired
    ApplyRecoveryFailure applyRecoveryFailure;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.setStock(STATION, 3, 1);
    }

    @Test
    @DisplayName("F-RNT-24 회수 실패 신고: 미회수면 이용 상태는 그대로 두고 장기 미회수로 바꿔 신고 시각과 함께 알린다")
    void marksUnrecovered() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");

        ApplyRecoveryFailureResult result = applyRecoveryFailure.execute(failure("F1", START.minusMinutes(5)));

        assertThat(result)
                .isEqualTo(new ApplyRecoveryFailureResult("F1", null, UsageStatus.UNRECOVERED, "THEFT", null, true));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("unrecovered_reason", "THEFT")
                .containsEntry("lost_cause", null)
                .containsEntry("is_long_unrecovered", true)
                .containsEntry("long_change_seq", 1L);
        assertThat(fixture.count("bike_usage WHERE long_resend_at = '2026-12-24T09:10:00+09:00'"
                        + " AND recovery_failed_at = '2026-12-24T08:55:00+09:00'"
                        + " AND state_changed_at = '2026-12-23T09:00:00+09:00'"))
                .isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.payload()).isEqualTo(json("""
                    {"bikeNo":"001-000001","isLongUnrecovered":true,"longChangeSeq":1,
                     "changedAt":"2026-12-24T08:55:00+09:00"}
                    """));
                });
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).isEmpty();
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "RECOVERY_FAIL")
                .containsEntry("bike_no", BIKE)
                .containsEntry("related_id", "F1")
                .containsEntry("dedupe_key", "RECOVERY_FAIL:F1")
                .containsEntry("status", "OPEN");
    }

    @Test
    @DisplayName("F-RNT-24 회수 실패 신고: 대기면 분실로 바꾸고 놓여 있던 대여소를 남기며, 보고 번호를 근거로 점검을 요청하고 재고를 줄인다")
    void losesIdle() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyRecoveryFailureResult result = applyRecoveryFailure.execute(failure("F1", START.minusMinutes(5)));

        assertThat(result)
                .isEqualTo(new ApplyRecoveryFailureResult("F1", null, UsageStatus.UNRECOVERED, "LOST", null, true));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "UNRECOVERED")
                .containsEntry("unrecovered_reason", "LOST")
                .containsEntry("lost_cause", "RECOVERY_FAIL")
                .containsEntry("pre_lost_station_id", STATION)
                .containsEntry("current_station_id", null)
                .containsEntry("is_long_unrecovered", true);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "IDLE")
                .containsEntry("to_status", "UNRECOVERED")
                .containsEntry("to_reason", "LOST")
                .containsEntry("from_station_id", STATION)
                .containsEntry("cause_type", "RECOVERY_FAIL")
                .containsEntry("cause_id", "F1");
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.messageKey()).isEqualTo(BIKE);
                    assertThat(event.payload()).isEqualTo(json("""
                    {"bikeNo":"001-000001","reasonType":"UNRECOVERED","action":"SET","setSeq":1,"basisId":"F1",
                     "occurredAt":"2026-12-24T08:55:00+09:00"}
                    """));
                });
        assertThat(fixture.restriction(BIKE, 1))
                .containsEntry("reason_type", "UNRECOVERED")
                .containsEntry("basis_id", "F1")
                .containsEntry("status", "ACTIVE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).hasSize(1);
        assertThat(fixture.row("SELECT * FROM anomaly")).containsEntry("station_id", STATION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "RENT_PENDING", "RIDING", "TEMP_LOCKED", "IN_TRANSIT", "IN_REPAIR"})
    @DisplayName("F-RNT-24 E6 미회수도 대기도 아니면 거절하고 지금 상태를 돌려준다")
    void rejectsState(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplyRecoveryFailureResult result = applyRecoveryFailure.execute(failure("F1", START));

        assertThat(result.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertThat(result.usageStatus()).hasToString(status);
        assertNothingChanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNRECOVERED", "IDLE"})
    @DisplayName("F-RNT-24 E6 신고한 뒤에 이용 상태나 대여소가 바뀐 자전거의 늦은 신고는 거절한다")
    void rejectsLateReport(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        ApplyRecoveryFailureResult late =
                applyRecoveryFailure.execute(failure("F1", START.minusDays(1).minusSeconds(1)));

        assertThat(late.rejectCode()).isEqualTo(RejectCode.STATE_MISMATCH);
        assertThat(late.isLongUnrecovered()).isFalse();
        assertNothingChanged();
        // 바뀐 시각과 같은 때의 신고는 늦은 것이 아니다
        assertThat(applyRecoveryFailure
                        .execute(failure("F2", START.minusDays(1)))
                        .rejectCode())
                .isNull();
    }

    @Test
    @DisplayName("API-RNT-36 이미 장기 미회수여도 새 신고면 차수를 올려 알린다. 늦게 온 앞 신고는 신고 시각을 되돌리지 않는다")
    void raisesSeqAgain() {
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
        applyRecoveryFailure.execute(failure("F1", START.minusMinutes(5)));
        clock.advance(Duration.ofHours(2));

        applyRecoveryFailure.execute(failure("F2", START.minusMinutes(30)));

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .extracting(event -> event.payload().get("longChangeSeq").asLong())
                .containsExactly(1L, 2L);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04"))
                .extracting(event -> event.payload().get("changedAt").asString())
                .containsOnly("2026-12-24T08:55:00+09:00");
        assertThat(fixture.count("bike_usage WHERE long_resend_at = '2026-12-24T11:10:00+09:00'"))
                .isOne();
        assertThat(fixture.count("anomaly")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-24 E5 같은 보고 번호는 처음 결과를 돌려주고 이상 건과 이벤트를 늘리지 않는다. 내용이 다르면 거절한다")
    void returnsFirstResult() {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        ApplyRecoveryFailureResult first = applyRecoveryFailure.execute(failure("F1", START.minusMinutes(5)));

        assertThat(applyRecoveryFailure.execute(failure("F1", START.minusMinutes(5))))
                .isEqualTo(first);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertThat(fixture.count("anomaly")).isOne();
        assertThatThrownBy(() -> applyRecoveryFailure.execute(failure("F1", START)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    @Test
    @DisplayName("F-RNT-24 E1 다른 지자체의 자전거와 사본에 없는 자전거는 거절한다")
    void rejectsUnknownBike() {
        assertThat(applyRecoveryFailure
                        .execute(failure("002-000001", "F1", START))
                        .rejectCode())
                .isEqualTo(RejectCode.NOT_TASK_BIKE);
        assertThat(applyRecoveryFailure.execute(failure("001-000009", "F2", START)))
                .isEqualTo(
                        new ApplyRecoveryFailureResult("F2", RejectCode.BIKE_NOT_REGISTERED, null, null, null, null));
    }

    private void assertNothingChanged() {
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("is_long_unrecovered", false)
                .containsEntry("long_change_seq", 0L);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
        assertThat(fixture.count("anomaly")).isZero();
        assertThat(fixture.count("usage_restriction")).isZero();
    }

    private static ApplyRecoveryFailureCommand failure(String reportId, OffsetDateTime reportedAt) {
        return failure(BIKE, reportId, reportedAt);
    }

    private static ApplyRecoveryFailureCommand failure(String bikeNo, String reportId, OffsetDateTime reportedAt) {
        return ApplyRecoveryFailureCommand.builder()
                .bikeNo(bikeNo)
                .failureReportId(reportId)
                .taskId("T1")
                .reportedAt(reportedAt)
                .build();
    }
}
