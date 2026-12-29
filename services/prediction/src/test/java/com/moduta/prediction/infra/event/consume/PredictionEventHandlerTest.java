package com.moduta.prediction.infra.event.consume;

import static com.moduta.prediction.PredictionTestConfig.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.port.TenantPort;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

/** 이벤트 내용은 보내는 서비스 API 명세서의 예시를 그대로 옮긴 것이다. */
@PredictionTest
class PredictionEventHandlerTest {

    private static final String STOCK_CHANGED = """
            {"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","availableCount":7,"stockSeq":318,
             "changedAt":"2026-12-19T15:42:10+09:00","isResend":true}""";
    private static final String RENT_CONFIRMED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010",
             "bikeNo":"001-000123","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
             "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00"}""";
    private static final String RIDE_ENDED = """
            {"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040",
             "bikeNo":"001-000123","startedAt":"2026-12-19T14:00:12+09:00",
             "rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","dueAt":"2026-12-19T15:00:12+09:00",
             "endedAt":"2026-12-19T15:20:40+09:00","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
             "endReason":"RETURNED","isLateReturn":true,"isNoCharge":false,"isCorrection":false}""";
    private static final String RELOCATION_COMPLETED = """
            {"tenantId":"001","visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071",
             "stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","completedAt":"2026-12-19T14:35:00+09:00",
             "deployedQty":4,"collectedQty":0}""";
    private static final String STATION_CHANGED = """
            {"tenantId":"001","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","stationVersion":7,
             "stationName":"가람역","changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110",
             "adminDongCode":"1111051500","latitude":37.5665,"longitude":126.978,"rackCount":12,
             "status":"OPERATING","beaconIds":["001-B017"]}""";
    private static final String TENANT_CHANGED = """
            {"tenantId":"001","changeType":"SCHEDULE","changeNo":4,"appliedNo":3,"previousAppliedNo":null,
             "appliedAt":"2026-12-01T00:00:00+09:00","operationStatus":"ACTIVE",
             "flags":{"isRentalAllowed":true,"isPassPurchaseAllowed":true},
             "reservation":{"reservationNo":4,"targetStatus":"PAUSED","effectiveAt":"2026-12-31T00:00:00+09:00",
                            "flags":{"isRentalAllowed":false,"isPassPurchaseAllowed":false}}}""";

    @Autowired
    StationStockChangedHandler stockHandler;

    @Autowired
    RentConfirmedHandler rentHandler;

    @Autowired
    RideEndedHandler rideHandler;

    @Autowired
    RelocationCompletedHandler relocationHandler;

    @Autowired
    StationChangedHandler stationHandler;

    @Autowired
    TenantStatusChangedHandler tenantHandler;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    Rows rows;

    @BeforeEach
    void activeTenant() {
        when(tenantPort.getStatus()).thenReturn(tenant(3, "ACTIVE"));
    }

    @Test
    @DisplayName("Prediction API 5장 자기 지역의 rental·field-ops·station 토픽과 중앙 tenant 토픽을 받는다")
    void listensTopics() {
        assertThat(listeners.getAllListenerContainers())
                .flatExtracting(container -> Arrays.asList(Objects.requireNonNull(
                        container.getContainerProperties().getTopics())))
                .contains(
                        "001.rental.station-stock-changed",
                        "001.rental.rent-confirmed",
                        "001.rental.ride-ended",
                        "001.field-ops.relocation-completed",
                        "001.station.station-changed",
                        "001.station.station-changed-bulk",
                        "central.tenant.status-changed");
    }

    @Test
    @DisplayName("EV-RNT-05 rental 명세서의 예시를 재고 기록과 최신 재고에 남기고, 두 번 와도 결과가 같다")
    void recordsStock() {
        stockHandler.handle(rental("EV-RNT-05", STOCK_CHANGED));
        stockHandler.handle(rental("EV-RNT-05", STOCK_CHANGED));

        assertThat(rows.row("SELECT * FROM stock_history"))
                .containsEntry("station_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101")
                .containsEntry("stock_seq", 318L)
                .containsEntry("stock_count", 7);
        assertThat(rows.count("station_stock WHERE changed_at = '2026-12-19T15:42:10+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("EV-RNT-01 대여 확정을 대여를 시작한 대여소와 시각으로 한 번만 남긴다")
    void recordsRent() {
        rentHandler.handle(rental("EV-RNT-01", RENT_CONFIRMED));
        rentHandler.handle(rental("EV-RNT-01", RENT_CONFIRMED));

        assertThat(rows.row("SELECT * FROM usage_event"))
                .containsEntry("rental_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                .containsEntry("usage_type", "RENT")
                .containsEntry("station_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101");
        assertThat(rows.count("usage_event WHERE occurred_at = '2026-12-19T14:00:12+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("EV-RNT-03 반납으로 끝난 대여를 반납 대여소와 확정 시각으로 한 번만 남긴다")
    void recordsReturn() {
        rideHandler.handle(rental("EV-RNT-03", RIDE_ENDED));
        rideHandler.handle(rental("EV-RNT-03", RIDE_ENDED));

        assertThat(rows.row("SELECT * FROM usage_event"))
                .containsEntry("usage_type", "RETURN")
                .containsEntry("station_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102");
        assertThat(rows.count("usage_event WHERE occurred_at = '2026-12-19T15:20:40+09:00'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED"})
    @DisplayName("F-PRD-03 3단계 반납이 아닌 종료는 반납 대여소가 없어도 오류 없이 넘기고 세지 않는다")
    void skipsOtherEnds(String endReason) {
        rideHandler.handle(rental(
                "EV-RNT-03",
                RIDE_ENDED
                        .replace("RETURNED", endReason)
                        .replace(
                                "\"returnStationId\":\"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102\"",
                                "\"returnStationId\":null")));

        assertThat(rows.count("usage_event")).isZero();
    }

    @Test
    @DisplayName("F-PRD-03 3단계 '정정' 표시가 붙은 반납은 세지 않는다")
    void skipsCorrection() {
        rideHandler.handle(rental("EV-RNT-03", RIDE_ENDED.replace("\"isCorrection\":false", "\"isCorrection\":true")));

        assertThat(rows.count("usage_event")).isZero();
    }

    @Test
    @DisplayName("EV-FOP-01 재배치 완료를 방문마다 한 번만 남긴다")
    void recordsRelocation() {
        relocationHandler.handle(EventEnvelopes.of("EV-FOP-01", "001", RELOCATION_COMPLETED));
        relocationHandler.handle(EventEnvelopes.of("EV-FOP-01", "001", RELOCATION_COMPLETED));

        assertThat(rows.row("SELECT * FROM relocation_done"))
                .containsEntry("visit_id", "0193d4e7-1da0-7fa4-a501-f4c7b1632071")
                .containsEntry("station_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                .containsEntry("deployed_qty", 4)
                .containsEntry("collected_qty", 0);
        assertThat(rows.count("relocation_done WHERE completed_at = '2026-12-19T14:35:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("EV-FOP-01 수거만 하거나 배치만 한 방문도 남긴다. 둘의 합은 1 이상이다")
    void recordsCollectionOnly() {
        relocationHandler.handle(EventEnvelopes.of(
                "EV-FOP-01",
                "001",
                RELOCATION_COMPLETED
                        .replace("\"deployedQty\":4", "\"deployedQty\":0")
                        .replace("\"collectedQty\":0", "\"collectedQty\":1")));

        assertThat(rows.row("SELECT * FROM relocation_done"))
                .containsEntry("deployed_qty", 0)
                .containsEntry("collected_qty", 1);
    }

    @Test
    @DisplayName("EV-STN-01 대여소를 사본에 반영하고, 지자체 사본이 없으면 tenant에 한 번 물어 채운다(D-PRD-13)")
    void copiesStation() {
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));

        assertThat(rows.row("SELECT * FROM station_copy"))
                .containsEntry("station_version", 7L)
                .containsEntry("station_name", "가람역")
                .containsEntry("rack_count", 12);
        assertThat(rows.count("station_copy WHERE changed_at = '2026-12-18T10:00:00+09:00'"))
                .isOne();
        assertThat(rows.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ACTIVE");
        verify(tenantPort, times(1)).getStatus();
    }

    @Test
    @DisplayName("F-PRD-04 2단계 tenant가 응답하지 않아도 대여소 변경은 반영하고, 10분 뒤의 변경에서 다시 묻는다")
    void copiesStationWithoutTenant() {
        when(tenantPort.getStatus()).thenThrow(new IllegalStateException("응답 없음"));
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED.replace("1632001", "1632002")));

        assertThat(rows.count("station_copy")).isEqualTo(2);
        assertThat(rows.count("tenant_snapshot")).isZero();
        verify(tenantPort, times(1)).getStatus();

        doReturn(tenant(3, "ACTIVE")).when(tenantPort).getStatus();
        clock.advance(Duration.ofMinutes(10));
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));
        assertThat(rows.count("tenant_snapshot")).isOne();
    }

    @Test
    @DisplayName("EV-TNT-02 지자체 상태의 예정과 현재를 반영한다")
    void copiesTenant() {
        tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED));

        assertThat(rows.row("SELECT * FROM tenant_snapshot"))
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_refresh_target", true)
                .containsEntry("latest_change_no", 4L)
                .containsEntry("reservation_no", 4L)
                .containsEntry("scheduled_status", "PAUSED");
    }

    @Test
    @DisplayName("F-PRD-04 3단계 다른 지자체의 변경은 버리고 tenant에 묻지도 않는다")
    void ignoresOtherTenant() {
        tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "002", TENANT_CHANGED.replace("\"001\"", "\"002\"")));
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "002", STATION_CHANGED.replace("\"001", "\"002")));

        assertThat(rows.count("tenant_snapshot")).isZero();
        assertThat(rows.count("station_copy")).isZero();
        verify(tenantPort, never()).getStatus();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "stationId":"001-      | "stationId":"002-
                    "availableCount":7     | "availableCount":-1
                    "availableCount":7     | "availableCount":7.5
                    "stockSeq":318         | "stockSeq":0
                    "stockSeq":318         | "stockSeq":null
                    "isResend":true        | "isResend":null
                    "changedAt":"2026-12-19T15:42:10+09:00" | "changedAt":null
                    """)
    @DisplayName("EV-RNT-05 계약과 다른 값이면 남기지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongStock(String from, String to) {
        assertUnreadable(() -> stockHandler.handle(rental("EV-RNT-05", STOCK_CHANGED.replace(from, to))));

        assertThat(rows.count("stock_history")).isZero();
        assertThat(rows.count("station_stock")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001" | "rentalId":null
                    "rentStationId":"001-  | "rentStationId":"002-
                    "startedAt":"2026-12-19T14:00:12+09:00" | "startedAt":null
                    """)
    @DisplayName("EV-RNT-01 계약과 다른 값이면 남기지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongRent(String from, String to) {
        assertUnreadable(() -> rentHandler.handle(rental("EV-RNT-01", RENT_CONFIRMED.replace(from, to))));

        assertThat(rows.count("usage_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "endReason":"RETURNED" | "endReason":null
                    "isCorrection":false   | "isCorrection":null
                    "endedAt":"2026-12-19T15:20:40+09:00" | "endedAt":null
                    "returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102" | "returnStationId":null
                    """)
    @DisplayName("EV-RNT-03 반납인데 대여소나 시각이 없는 등 계약과 다른 값이면 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongReturn(String from, String to) {
        assertUnreadable(() -> rideHandler.handle(rental("EV-RNT-03", RIDE_ENDED.replace(from, to))));

        assertThat(rows.count("usage_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"       | "tenantId":"002"
                    "visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071" | "visitId":""
                    "stationId":"001-      | "stationId":"002-
                    "deployedQty":4        | "deployedQty":-1
                    "deployedQty":4        | "deployedQty":0
                    "collectedQty":0       | "collectedQty":null
                    """)
    @DisplayName("EV-FOP-01 봉투와 지자체가 다르거나 계약과 다른 값이면 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongRelocation(String from, String to) {
        assertUnreadable(() -> relocationHandler.handle(
                EventEnvelopes.of("EV-FOP-01", "001", RELOCATION_COMPLETED.replace(from, to))));

        assertThat(rows.count("relocation_done")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"       | "tenantId":"002"
                    "stationId":"001-      | "stationId":"002-
                    "stationVersion":7     | "stationVersion":0
                    "stationName":"가람역"  | "stationName":null
                    "stationName":"가람역"  | "stationName":""
                    "latitude":37.5665     | "latitude":97
                    "rackCount":12         | "rackCount":0
                    "OPERATING"            | "OPEN"
                    """)
    @DisplayName("EV-STN-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 tenant에 묻지도 않는다")
    void rejectsWrongStation(String from, String to) {
        assertUnreadable(
                () -> stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED.replace(from, to))));

        assertThat(rows.count("station_copy")).isZero();
        verify(tenantPort, never()).getStatus();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"            | "tenantId":"002"
                    "SCHEDULE"                  | "MOVE"
                    "SCHEDULE"                  | "CANCEL"
                    "SCHEDULE"                  | "APPLY"
                    "changeNo":4                | "changeNo":5
                    "changeNo":4                | "changeNo":2
                    "reservation":{             | "reservation":null,"other":{
                    "appliedNo":3               | "appliedNo":null
                    "operationStatus":"ACTIVE"  | "operationStatus":"OPEN"
                    "targetStatus":"PAUSED"     | "targetStatus":null
                    "targetStatus":"PAUSED"     | "targetStatus":"ACTIVE"
                    """)
    @DisplayName("EV-TNT-02 봉투와 지자체가 다르거나 변경 종류와 값이 맞지 않으면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongTenant(String from, String to) {
        assertUnreadable(
                () -> tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED.replace(from, to))));

        assertThat(rows.count("tenant_snapshot")).isZero();
    }

    private static EventEnvelope rental(String eventType, String payload) {
        return EventEnvelopes.of(eventType, "001", payload);
    }

    private static void assertUnreadable(Runnable handle) {
        assertThatExceptionOfType(UnreadableEventException.class).isThrownBy(handle::run);
    }
}
