package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.PlacementFailure;
import com.moduta.simulator.domain.device.PlacementFailure.Reason;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class PlaceBikesTest {

    private static final String STATION = "001-S1";
    private static final String BIKE = "001-000001";

    @Autowired
    PlaceBikes placeBikes;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void addStation() {
        fixture.changeStation(STATION, 1, 10, "OPERATING");
    }

    @Test
    @DisplayName("F-SIM-02 기본 흐름 대여소에 놓고 자전거마다 조작 기록을 남긴다. 잠금 결과는 만들지 않는다")
    void placesAtStation() {
        String deviceId = fixture.linked(BIKE);

        PlaceBikesResult result = placeAtStation(BIKE, BIKE);

        assertThat(result.getPlacedCount()).isOne();
        assertThat(result.getFailures()).isEmpty();
        assertThat(fixture.location(deviceId))
                .containsEntry("location_type", "STATION")
                .containsEntry("station_id", STATION)
                .containsEntry("latitude", null);
        assertThat(fixture.location(deviceId).get("stopped_at")).isNotNull();
        assertThat(fixture.count("lock_result")).isZero();
        assertThat(fixture.actions("PLACE"))
                .singleElement()
                .satisfies(action -> assertThat(action)
                        .containsEntry("target_type", "DEVICE")
                        .containsEntry("target_id", deviceId)
                        .containsEntry("bike_no", BIKE)
                        .containsEntry("detail", "{\"placeType\": \"STATION\", \"stationId\": \"001-S1\"}"));
    }

    @Test
    @DisplayName("F-SIM-02 3단계 다른 곳에 놓으면 최근 인식 비콘을 지운다")
    void clearsBeacon() {
        String deviceId = fixture.linked(BIKE);
        placeAtStation(BIKE);
        fixture.jdbc().sql("""
                UPDATE virtual_location
                SET own_beacon_id = '001-B1', own_beacon_seen_at = now(), other_beacon_tenant_id = '002',
                    other_beacon_id = '002-B1', other_beacon_seen_at = now()
                """).update();

        place(PlaceType.WAREHOUSE, null, null, null, BIKE);

        assertThat(fixture.location(deviceId))
                .containsEntry("location_type", "WAREHOUSE")
                .containsEntry("own_beacon_id", null)
                .containsEntry("other_beacon_id", null)
                .containsEntry("stopped_at", null);
    }

    @Test
    @DisplayName("F-SIM-02 3단계 정비센터에 좌표를 주면 그 좌표에, 주지 않으면 마지막 좌표에 놓는다")
    void placesAtCenter() {
        String deviceId = fixture.linked(BIKE);
        place(PlaceType.CENTER, null, null, null, BIKE);
        assertThat(fixture.location(deviceId))
                .containsEntry("location_type", "CENTER")
                .containsEntry("latitude", null);

        placeAtStation(BIKE);
        place(PlaceType.CENTER, null, null, null, BIKE);
        assertCoordinates(deviceId, "37.5665000", "126.9780000");

        place(PlaceType.CENTER, null, 35.1, 129.2, BIKE);
        assertCoordinates(deviceId, "35.1000000", "129.2000000");
    }

    @Test
    @DisplayName("F-SIM-02 3단계 이동 중이던 자전거는 지금 계산한 좌표로 놓고 이동과 도착 뒤 잠금을 지운다")
    void placesMovingBike() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        String deviceId = fixture.linked(BIKE);
        fixture.startMoving(deviceId);
        clock.advance(Duration.ofMinutes(3));

        assertThat(place(PlaceType.CENTER, null, null, null, BIKE).getPlacedCount())
                .isOne();

        assertCoordinates(deviceId, "37.3000000", "127.3000000");
        assertThat(fixture.location(deviceId))
                .containsEntry("move_arrive_at", null)
                .containsEntry("is_lock_on_arrival", false);
    }

    @Test
    @DisplayName("F-SIM-02 E1 식별번호가 연결되지 않은 자전거만 빼고 놓는다")
    void skipsUnlinked() {
        fixture.linked(BIKE);

        PlaceBikesResult result = placeAtStation("001-000009", BIKE);

        assertThat(result.getPlacedCount()).isOne();
        assertThat(result.getFailures()).containsExactly(new PlacementFailure("001-000009", Reason.NOT_LINKED));
    }

    @Test
    @DisplayName("F-SIM-02 E2 열려 있거나 세션이 있는 자전거는 놓지 않는다. 재부팅으로 세션 키를 버린 세션도 같다")
    void skipsBikeInUse() {
        String opened = fixture.linked("001-000001");
        fixture.open(opened);
        fixture.addSession(fixture.linked("001-000002"), true);
        fixture.addSession(fixture.linked("001-000003"), false);

        PlaceBikesResult result = placeAtStation("001-000003", "001-000002", "001-000001");

        assertThat(result.getPlacedCount()).isZero();
        assertThat(result.getFailures())
                .containsExactly(
                        new PlacementFailure("001-000003", Reason.OPEN_OR_IN_SESSION),
                        new PlacementFailure("001-000002", Reason.OPEN_OR_IN_SESSION),
                        new PlacementFailure("001-000001", Reason.OPEN_OR_IN_SESSION));
        assertThat(fixture.location(opened)).containsEntry("location_type", "WAREHOUSE");
        assertThat(fixture.count("console_action WHERE action_type = 'PLACE'")).isZero();
    }

    @Test
    @DisplayName("F-SIM-02 E3 대여소 사본에 없는 대여소면 전체를 거절한다")
    void rejectsUnknownStation() {
        fixture.linked(BIKE);

        assertRejected(SimulatorErrorCode.SIM_STATION_NOT_FOUND, PlaceType.STATION, "001-S9", null, null);
    }

    @Test
    @DisplayName("API-SIM-03 놓을 곳에 맞지 않는 대여소 번호나 좌표가 오면 거절한다")
    void rejectsValuesForOtherPlace() {
        fixture.linked(BIKE);

        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, PlaceType.STATION, null, null, null);
        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, PlaceType.STATION, STATION, 37.0, 127.0);
        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, PlaceType.WAREHOUSE, STATION, null, null);
        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, PlaceType.WAREHOUSE, null, 37.0, 127.0);
        assertRejected(SimulatorErrorCode.SIM_INVALID_REQUEST, PlaceType.CENTER, null, 37.0, null);
    }

    private void assertRejected(
            SimulatorErrorCode code,
            PlaceType type,
            @Nullable String stationId,
            @Nullable Double latitude,
            @Nullable Double longitude) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> place(type, stationId, latitude, longitude, BIKE))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private void assertCoordinates(String deviceId, String latitude, String longitude) {
        Map<String, Object> location = fixture.location(deviceId);
        assertThat(location.get("latitude")).isEqualTo(new BigDecimal(latitude));
        assertThat(location.get("longitude")).isEqualTo(new BigDecimal(longitude));
    }

    private PlaceBikesResult placeAtStation(String... bikeNos) {
        return place(PlaceType.STATION, STATION, null, null, bikeNos);
    }

    private PlaceBikesResult place(
            PlaceType type,
            @Nullable String stationId,
            @Nullable Double latitude,
            @Nullable Double longitude,
            String... bikeNos) {
        return placeBikes.execute(PlaceBikesCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNos(List.of(bikeNos))
                .placeType(type)
                .stationId(stationId)
                .latitude(latitude)
                .longitude(longitude)
                .build());
    }
}
