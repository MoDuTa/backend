package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.OTHER_KEY;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.TENANT;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bikeWithoutKey;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.reason;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyBikeChangeTest {

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-26 1단계 처음 받은 자전거는 등록 이벤트가 아니어도 미배치로 만들고 현재 대여소를 비운다")
    void createsUsage() {
        assertThat(applyBikeChange.execute(bike(BIKE, 4, "INSPECTION"))).isTrue();

        assertThat(fixture.row("SELECT * FROM bike_copy"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("bike_version", 4L)
                .containsEntry("operation_status", "INSPECTION");
        assertThat(fixture.row("SELECT * FROM bike_usage"))
                .containsEntry("usage_status", "UNPLACED")
                .containsEntry("current_station_id", null);
        assertThat(fixture.row("SELECT * FROM bike_usage_history"))
                .containsEntry("from_status", null)
                .containsEntry("to_status", "UNPLACED")
                .containsEntry("cause_type", "REGISTERED");
        assertThat(events()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-26 2단계 사본보다 큰 버전만 반영하고, 이용 정보는 다시 만들지 않는다")
    void appliesOnlyNewer() {
        applyBikeChange.execute(bike(BIKE, 4, "INSPECTION"));

        assertThat(applyBikeChange.execute(bike(BIKE, 4, "ACTIVE"))).isFalse();
        assertThat(applyBikeChange.execute(bike(BIKE, 3, "ACTIVE"))).isFalse();
        assertThat(fixture.row("SELECT * FROM bike_copy")).containsEntry("operation_status", "INSPECTION");

        assertThat(applyBikeChange.execute(bike(BIKE, 5, "ACTIVE"))).isTrue();
        assertThat(fixture.row("SELECT * FROM bike_copy"))
                .containsEntry("operation_status", "ACTIVE")
                .containsEntry("bike_version", 5L);
        assertThat(fixture.count("bike_usage_history")).isOne();
    }

    @Test
    @DisplayName("F-RNT-26 1단계 교체 중인 두 키와 만료 시각을 두고, 비어 오면 사본의 키를 지운다(D-RNT-105, D-RNT-146)")
    void replacesKeys() {
        applyBikeChange.execute(
                BikeSnapshot.of(TENANT, BIKE, 2L, "ACTIVE", KEY, OTHER_KEY, START.plusDays(1), List.of()));

        assertThat(fixture.row("SELECT * FROM bike_copy"))
                .containsEntry("current_public_key", Base64.getDecoder().decode(KEY))
                .containsEntry("previous_public_key", Base64.getDecoder().decode(OTHER_KEY));
        assertThat(fixture.count("bike_copy WHERE previous_key_expires_at = '2026-12-25T09:00:00+09:00'"))
                .isOne();

        applyBikeChange.execute(bikeWithoutKey(BIKE, 3, "ACTIVE"));

        assertThat(fixture.row("SELECT * FROM bike_copy"))
                .containsEntry("current_public_key", null)
                .containsEntry("previous_public_key", null)
                .containsEntry("previous_key_expires_at", null);
    }

    @Test
    @DisplayName("F-RNT-26 1단계 대기 자전거가 대여 가능에서 빠지거나 들어오면 재고를 바꾸고 EV-RNT-05를 보낸다(D-RNT-70)")
    void changesStock() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 3, 7);

        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION"));
        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", 2)
                .containsEntry("stock_seq", 8L);

        applyBikeChange.execute(bike(BIKE, 3, "DEVICE_CHECK"));
        applyBikeChange.execute(bike(BIKE, 4, "ACTIVE"));
        applyBikeChange.execute(bikeWithoutKey(BIKE, 5, "ACTIVE"));

        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", 2)
                .containsEntry("stock_seq", 10L);
        assertThat(events()).hasSize(3);
        OutboxEvents.Saved first = events().getFirst();
        assertThat(first.topic()).isEqualTo("001.rental.station-stock-changed");
        assertThat(first.messageKey()).isEqualTo(STATION);
        assertThat(first.payload())
                .isEqualTo(json("{\"stationId\":\"001-S1\",\"availableCount\":2,\"stockSeq\":8,"
                        + "\"changedAt\":\"2026-12-24T09:00:00+09:00\",\"isResend\":false}"));
        assertThat(events().get(1).payload().get("availableCount").asInt()).isEqualTo(3);
        assertThat(events().get(2).payload().get("availableCount").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-26 1단계 대기가 아닌 자전거는 운영 상태가 바뀌어도 재고를 바꾸지 않는다")
    void keepsStockUnlessIdle() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.setStock(STATION, 3, 7);

        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION"));

        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(events()).isEmpty();
    }

    @Test
    @DisplayName("ERD 3.24 재고가 이미 0이면 음수로 만들지 않는다")
    void neverGoesNegative() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 0, 7);

        assertThat(applyBikeChange.execute(bike(BIKE, 2, "INSPECTION"))).isTrue();

        assertThat(fixture.row("SELECT * FROM station_stock"))
                .containsEntry("available_count", 0)
                .containsEntry("stock_seq", 7L);
        assertThat(events()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-26 1단계 bike가 지정을 반영하면 요청을 그만 보내고, 대여는 bike의 운영 상태로 막는다(D-RNT-108)")
    void confirmsRestriction() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 0, 1);
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 3);

        // 점검으로 바뀌기 전부터 요청한 사용 제한으로 빠져 있었으므로 재고는 그대로다
        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("BREAKDOWN_REPORT", null, 3, true)));
        assertThat(fixture.restriction(BIKE, 3))
                .containsEntry("status", "ACTIVE")
                .containsEntry("applied_seq", 3L)
                .containsEntry("next_send_at", null);
        assertThat(events()).isEmpty();

        // bike의 관리자가 점검을 끝내 사유가 풀렸다
        applyBikeChange.execute(bike(BIKE, 3, "ACTIVE", reason("BREAKDOWN_REPORT", null, 3, false)));
        assertThat(fixture.restriction(BIKE, 3))
                .containsEntry("status", "CLEARED")
                .containsEntry("clear_seq", null);
        assertThat(events()).hasSize(1);
        assertThat(events().getFirst().payload().get("availableCount").asInt()).isOne();

        // 같은 사유를 다시 지정할 수 있다
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 4);
        assertThat(fixture.restriction(BIKE, 4)).containsEntry("status", "ACTIVE");
    }

    @Test
    @DisplayName("F-RNT-26 1단계 아직 반영하지 않은 지정이 있으면 운영 상태가 운영이어도 재고에 넣지 않는다")
    void keepsPendingRestriction() {
        applyBikeChange.execute(bike(BIKE, 1, "INSPECTION"));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 0, 1);
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 3);

        applyBikeChange.execute(bike(BIKE, 2, "ACTIVE", reason("BREAKDOWN_REPORT", null, 2, false)));

        assertThat(fixture.restriction(BIKE, 3))
                .containsEntry("status", "ACTIVE")
                .containsEntry("applied_seq", 2L);
        assertThat(fixture.restriction(BIKE, 3).get("next_send_at")).isNotNull();
        assertThat(events()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-26 1단계 미회수 전환은 근거 번호별로 확인하고 다른 근거의 큰 순번으로 지우지 않는다")
    void confirmsPerBasis() {
        applyBikeChange.execute(bike(BIKE, 1, "ACTIVE"));
        fixture.restrict(BIKE, "UNRECOVERED", "H1", 2);
        fixture.restrict(BIKE, "UNRECOVERED", "H2", 5);

        applyBikeChange.execute(bike(BIKE, 2, "INSPECTION", reason("UNRECOVERED", "H2", 5, true)));

        assertThat(fixture.restriction(BIKE, 2)).containsEntry("applied_seq", 0L);
        assertThat(fixture.restriction(BIKE, 2).get("next_send_at")).isNotNull();
        assertThat(fixture.restriction(BIKE, 5))
                .containsEntry("applied_seq", 5L)
                .containsEntry("next_send_at", null);
    }

    private List<OutboxEvents.Saved> events() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05");
    }
}
