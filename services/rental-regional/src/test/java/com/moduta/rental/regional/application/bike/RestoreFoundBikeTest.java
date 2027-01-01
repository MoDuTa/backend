package com.moduta.rental.regional.application.bike;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeResult;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.ApplyTenantStatus;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.FieldSetup;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class RestoreFoundBikeTest {

    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";

    @Autowired
    RestoreFoundBike restoreFoundBike;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        fixture.setStock(STATION, 3, 1);
        FieldSetup.place(fixture.jdbc(), "UNRECOVERED");
    }

    @Test
    @DisplayName("F-RNT-09 2~4단계 미회수 자전거를 발견 대여소의 대기로 되돌리고 장기 미회수를 풀어 알린다. 점검은 그대로라 재고는 늘지 않는다")
    void restores() {
        fixture.jdbc().sql("""
                UPDATE bike_usage SET unrecovered_reason = 'LOST', lost_cause = 'RECOVERY_FAIL',
                    pre_lost_station_id = '001-S2', is_long_unrecovered = true, long_change_seq = 1,
                    long_resend_at = state_changed_at, recovery_failed_at = state_changed_at
                """).update();
        fixture.restrict(BIKE, "UNRECOVERED", "F1", 1);

        RestoreFoundBikeResult result = restoreFoundBike.execute(finding(BIKE, STATION, "대여소 뒤편에서 발견"));

        assertThat(result).isEqualTo(new RestoreFoundBikeResult(BIKE, UsageStatus.IDLE, STATION, false));
        assertThat(FieldSetup.usage(fixture.jdbc()))
                .containsEntry("usage_status", "IDLE")
                .containsEntry("current_station_id", STATION)
                .containsEntry("unrecovered_reason", null)
                .containsEntry("lost_cause", null)
                .containsEntry("pre_lost_station_id", null)
                .containsEntry("is_long_unrecovered", false)
                .containsEntry("long_resend_at", null);
        assertThat(fixture.count("bike_usage WHERE state_changed_at = '2026-12-24T09:00:00+09:00'"))
                .isOne();
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("from_status", "UNRECOVERED")
                .containsEntry("to_status", "IDLE")
                .containsEntry("to_station_id", STATION)
                .containsEntry("cause_type", "FOUND")
                .containsEntry("cause_id", null)
                .containsEntry("actor_id", ADMIN)
                .containsEntry("memo", "대여소 뒤편에서 발견");
        assertThat(OutboxEvents.all(fixture.jdbc()))
                .singleElement()
                .satisfies(event -> assertThat(event.payload()).isEqualTo(json("""
                        {"bikeNo":"001-000001","isLongUnrecovered":false,"longChangeSeq":2,
                         "changedAt":"2026-12-24T09:00:00+09:00"}
                        """)));
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-09 4단계, R-RNT-14 장기 미회수가 아니면 알리지 않는다. 미회수인 동안 점검이 풀렸으면 재고를 늘린다")
    void addsStockWhenRentable() {
        restoreFoundBike.execute(finding(BIKE, STATION, null));

        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-04")).isEmpty();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).hasSize(1);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 4);
        assertThat(FieldSetup.lastHistory(fixture.jdbc()))
                .containsEntry("actor_id", ADMIN)
                .containsEntry("memo", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNPLACED", "IDLE", "RENT_PENDING", "RIDING", "TEMP_LOCKED", "IN_TRANSIT", "IN_REPAIR"})
    @DisplayName("F-RNT-09 E1 그사이 회수되는 등 미회수가 아니면 거절하고 그대로 둔다")
    void rejectsOtherStatus(String status) {
        FieldSetup.place(fixture.jdbc(), status);

        assertRejected(finding(BIKE, STATION, null), RentalErrorCode.RNT_BIKE_NOT_UNRECOVERED, status);
    }

    @Test
    @DisplayName("API-RNT-22 사본에 없는 자전거나 대여소면 404로 거절한다")
    void rejectsUnknown() {
        assertRejected(finding("001-000009", STATION, null), RentalErrorCode.RNT_BIKE_NOT_FOUND, "UNRECOVERED");
        assertRejected(finding("002-000001", STATION, null), RentalErrorCode.RNT_BIKE_NOT_FOUND, "UNRECOVERED");
        assertRejected(finding(BIKE, "001-S9", null), RentalErrorCode.RNT_STATION_NOT_FOUND, "UNRECOVERED");
        assertRejected(finding(BIKE, "002-S1", null), RentalErrorCode.RNT_STATION_NOT_FOUND, "UNRECOVERED");
    }

    @Test
    @DisplayName("D-RNT-73 운영 종료한 지자체에서는 관리자의 발견 처리를 거절한다")
    void rejectsEndedTenant() {
        applyTenantStatus.execute(tenantEvent("APPLY", 1, 1, "ENDED", null));

        assertRejected(finding(BIKE, STATION, null), RentalErrorCode.RNT_TENANT_ENDED, "UNRECOVERED");
    }

    private void assertRejected(RestoreFoundBikeCommand command, RentalErrorCode code, String status) {
        assertThatThrownBy(() -> restoreFoundBike.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(code));
        assertThat(FieldSetup.usage(fixture.jdbc())).containsEntry("usage_status", status);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
    }

    private static RestoreFoundBikeCommand finding(String bikeNo, String stationId, @Nullable String memo) {
        return RestoreFoundBikeCommand.builder()
                .bikeNo(bikeNo)
                .stationId(stationId)
                .memo(memo)
                .adminId(ADMIN)
                .build();
    }
}
