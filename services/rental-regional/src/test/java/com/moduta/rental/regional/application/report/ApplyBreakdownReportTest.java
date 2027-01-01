package com.moduta.rental.regional.application.report;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportCommand;
import com.moduta.rental.regional.application.report.dto.ApplyBreakdownReportResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.request.RejectCode;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyBreakdownReportTest {

    @Autowired
    ApplyBreakdownReport applyBreakdownReport;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.setStock(STATION, 3, 1);
    }

    @Test
    @DisplayName("F-RNT-25 고장 신고: 이용 상태는 그대로 두고 점검을 요청하며, 요청한 순간부터 재고에서 뺀다")
    void requestsInspection() {
        FieldSetup.place(fixture.jdbc(), "IDLE");

        ApplyBreakdownReportResult result =
                applyBreakdownReport.execute(report(BIKE, "P1", "BRAKE", START.minusMinutes(5)));

        assertThat(result).isEqualTo(new ApplyBreakdownReportResult("P1", null, 1L));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","reasonType":"BREAKDOWN_REPORT","action":"SET","setSeq":1,
                         "occurredAt":"2026-12-24T08:55:00+09:00"}
                        """)));
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(fixture.count("external_request WHERE request_type = 'BREAKDOWN' AND result_code = 'APPLIED'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"UNPLACED", "RENT_PENDING", "RIDING", "TEMP_LOCKED", "IN_TRANSIT", "IN_REPAIR", "UNRECOVERED"})
    @DisplayName("F-RNT-25 고장 신고: 대여 중이어도 받고 이용 상태와 재고는 바꾸지 않는다")
    void acceptsAnyState(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        assertThat(applyBreakdownReport
                        .execute(report(BIKE, "P1", "BRAKE", START))
                        .setSeq())
                .isEqualTo(1);

        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-234 같은 신고 번호는 처음 순번을 돌려주고 다시 요청하지 않는다. 고장 세부 유형이나 신고 시각이 다르면 거절한다")
    void returnsFirstResult() {
        FieldSetup.place(fixture.jdbc(), "IDLE");
        ApplyBreakdownReportResult first = applyBreakdownReport.execute(report(BIKE, "P1", "BRAKE", START));
        applyBreakdownReport.execute(report(BIKE, "P2", "CHAIN", START));

        assertThat(applyBreakdownReport.execute(report(BIKE, "P1", "BRAKE", START)))
                .isEqualTo(first);

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(2);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertConflict(report(BIKE, "P1", "CHAIN", START));
        assertConflict(report(BIKE, "P1", "BRAKE", START.plusSeconds(1)));
        assertConflict(report("001-000009", "P1", "BRAKE", START));
    }

    @Test
    @DisplayName("F-RNT-25 E3 등록되지 않은 자전거면 거절하고, 뒤에 등록돼도 같은 신고 번호에는 처음 결과를 돌려준다")
    void rejectsUnregistered() {
        ApplyBreakdownReportCommand command = report("001-000009", "P1", "BRAKE", START);
        ApplyBreakdownReportResult rejected =
                new ApplyBreakdownReportResult("P1", RejectCode.BIKE_NOT_REGISTERED, null);

        assertThat(applyBreakdownReport.execute(command)).isEqualTo(rejected);
        applyBikeChange.execute(bike("001-000009", 1, "ACTIVE"));

        assertThat(applyBreakdownReport.execute(command)).isEqualTo(rejected);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-32 자전거 식별번호 앞자리가 이 지역이 아니면 403으로 거절하고 남기지 않는다")
    void rejectsOtherTenant() {
        assertThatThrownBy(() -> applyBreakdownReport.execute(report("002-000001", "P1", "BRAKE", START)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TENANT_MISMATCH));
        assertThat(fixture.count("external_request")).isZero();
    }

    private void assertConflict(ApplyBreakdownReportCommand command) {
        assertThatThrownBy(() -> applyBreakdownReport.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_REQUEST_CONFLICT));
    }

    private static ApplyBreakdownReportCommand report(
            String bikeNo, String reportId, String faultType, OffsetDateTime reportedAt) {
        return ApplyBreakdownReportCommand.builder()
                .bikeNo(bikeNo)
                .reportId(reportId)
                .faultType(faultType)
                .reportedAt(reportedAt)
                .build();
    }
}
