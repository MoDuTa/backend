package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.PlaceTenantBikesResult;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.PlacementFailure;
import com.moduta.simulator.domain.device.PlacementFailure.Reason;
import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class PlaceTenantBikesTest {

    @Autowired
    PlaceTenantBikes placeTenantBikes;

    @Autowired
    PlaceBikes placeBikes;

    @Autowired
    OperateBike operateBike;

    @Autowired
    MovableClock clock;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    HeldRows rows;

    @Test
    @DisplayName("F-SIM-02 A1 창고에 있는 자전거를 운영 대여소에만 거치대 수 안에서 고르게 놓고 나머지는 창고에 남긴다")
    void distributesEvenly() {
        fixture.changeStation("001-S1", 1, 2, "OPERATING");
        fixture.changeStation("001-S2", 1, 1, "OPERATING");
        fixture.changeStation("001-S3", 1, 9, "PAUSED");
        fixture.changeStation("002-S1", 1, 9, "OPERATING");
        linkBikes(4);
        fixture.linked("002-000001");

        PlaceTenantBikesResult result = placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");

        assertThat(result.getPlacedCount()).isEqualTo(3);
        assertThat(result.getStationCount()).isEqualTo(2);
        assertThat(result.getRemainingCount()).isEqualTo(1);
        assertThat(result.getFailures()).isEmpty();
        assertThat(placedAt("001-S1")).isEqualTo(2);
        assertThat(placedAt("001-S2")).isEqualTo(1);
        assertThat(placedAt("001-S3") + placedAt("002-S1")).isZero();
        assertThat(fixture.actions("PLACE_BULK"))
                .singleElement()
                .satisfies(
                        action -> assertThat(action)
                                .containsEntry("target_type", "TENANT")
                                .containsEntry("target_id", "001")
                                .containsEntry(
                                        "detail",
                                        "{\"placedCount\": 3, \"failureCount\": 0, \"stationCount\": 2, \"remainingCount\": 1}"));
    }

    @Test
    @DisplayName("F-SIM-02 A1 다시 불러도 이미 놓은 자전거는 움직이지 않고, 놓인 수를 더해 거치대 수를 지킨다")
    void keepsPlacedBikes() {
        fixture.changeStation("001-S1", 1, 3, "OPERATING");
        linkBikes(2);
        placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");
        fixture.linked("001-000008");
        fixture.linked("001-000009");

        PlaceTenantBikesResult again = placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");

        assertThat(again.getPlacedCount()).isEqualTo(1);
        assertThat(again.getRemainingCount()).isEqualTo(1);
        assertThat(placedAt("001-S1")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-SIM-02 A1 ERD 3.2 도착 시각이 지난 자전거는 아직 확정하지 않았어도 놓인 수에 더한다")
    void countsArrivedBikes() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        fixture.changeStation("001-S1", 1, 1, "OPERATING");
        moveToStation("001-000001", "001-S1", 60);
        fixture.linked("001-000002");
        clock.moveTo(DeviceTestConfig.START.plusSeconds(60).toZonedDateTime());

        PlaceTenantBikesResult result = placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");

        assertThat(result.getPlacedCount()).isZero();
        assertThat(result.getRemainingCount()).isOne();
    }

    @Test
    @DisplayName("F-SIM-02 A1 ERD 3.2 대여소를 기다리는 사이 도착한 자전거도 놓인 수에 더해 거치대 수를 넘지 않는다")
    void countsBikesArrivedWhileWaiting() throws Exception {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        fixture.changeStation("001-S1", 1, 1, "OPERATING");
        moveToStation("001-000001", "001-S1", 60);
        fixture.linked("001-000002");
        clock.moveTo(DeviceTestConfig.START.plusSeconds(59).toZonedDateTime());

        Future<PlaceTenantBikesResult> placing = rows.whileHolding(
                "SELECT 1 FROM station_copy WHERE station_id = '001-S1' FOR UPDATE",
                () -> placeTenantBikes.execute(DeviceTestConfig.ROOT, "001"),
                () -> clock.moveTo(DeviceTestConfig.START.plusSeconds(60).toZonedDateTime()));

        PlaceTenantBikesResult result = placing.get(10, TimeUnit.SECONDS);
        assertThat(result.getPlacedCount()).isZero();
        assertThat(result.getRemainingCount()).isOne();
    }

    @Test
    @DisplayName("F-SIM-02 A1 ERD 3.2 창고의 단말을 기다리는 사이 도착한 자전거도 놓인 수에 더하고, 놓은 시각은 단말을 잡은 뒤다")
    void countsBikesArrivedWhileWaitingForDevice() throws Exception {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        fixture.changeStation("001-S1", 1, 2, "OPERATING");
        moveToStation("001-000001", "001-S1", 60);
        String waiting = fixture.linked("001-000002");
        fixture.linked("001-000003");
        clock.moveTo(DeviceTestConfig.START.plusSeconds(59).toZonedDateTime());

        Future<PlaceTenantBikesResult> placing = rows.whileHolding(
                "SELECT 1 FROM virtual_device WHERE bike_no = '001-000002' FOR UPDATE",
                () -> placeTenantBikes.execute(DeviceTestConfig.ROOT, "001"),
                () -> clock.moveTo(DeviceTestConfig.START.plusSeconds(60).toZonedDateTime()));

        PlaceTenantBikesResult result = placing.get(10, TimeUnit.SECONDS);
        assertThat(result.getPlacedCount()).isOne();
        assertThat(result.getRemainingCount()).isOne();
        assertThat(((Timestamp) fixture.location(waiting).get("stopped_at")).toInstant())
                .isEqualTo(DeviceTestConfig.START.plusSeconds(60).toInstant());
    }

    @Test
    @DisplayName("F-SIM-02 A1 E2 창고에 있어도 열려 있거나 세션이 있으면 놓지 않고 알린다")
    void reportsBikeInUse() {
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        fixture.open(fixture.linked("001-000001"));
        fixture.addSession(fixture.linked("001-000002"), false);
        fixture.linked("001-000003");

        PlaceTenantBikesResult result = placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");

        assertThat(result.getPlacedCount()).isEqualTo(1);
        assertThat(result.getRemainingCount()).isZero();
        assertThat(result.getFailures())
                .containsExactly(
                        new PlacementFailure("001-000001", Reason.OPEN_OR_IN_SESSION),
                        new PlacementFailure("001-000002", Reason.OPEN_OR_IN_SESSION));
    }

    @Test
    @DisplayName("F-SIM-02 A1 운영 대여소가 없으면 모두 창고에 남긴다")
    void leavesAllWithoutStation() {
        linkBikes(2);

        PlaceTenantBikesResult result = placeTenantBikes.execute(DeviceTestConfig.ROOT, "001");

        assertThat(result.getPlacedCount()).isZero();
        assertThat(result.getStationCount()).isZero();
        assertThat(result.getRemainingCount()).isEqualTo(2);
    }

    @RepeatedTest(10)
    @DisplayName("F-SIM-02 A1 일괄 놓기가 동시에 두 번 와도 거치대 수를 넘지 않는다")
    void neverExceedsCapacity() {
        fixture.changeStation("001-S1", 1, 2, "OPERATING");
        fixture.changeStation("001-S2", 1, 1, "OPERATING");
        linkBikes(5);

        var outcomes = ConcurrentCalls.twice(
                () -> placeTenantBikes.execute(DeviceTestConfig.ROOT, "001").getPlacedCount());

        assertThat(outcomes).extracting(outcome -> outcome.value()).containsExactlyInAnyOrder(3, 0);
        assertThat(placedAt("001-S1")).isEqualTo(2);
        assertThat(placedAt("001-S2")).isEqualTo(1);
    }

    @RepeatedTest(10)
    @DisplayName("F-SIM-02 목록 놓기와 일괄 놓기가 겹쳐도 멈추지 않고 자전거마다 한 곳에만 놓는다")
    void placesWithBulkTogether() {
        fixture.changeStation("001-S1", 1, 10, "OPERATING");
        fixture.changeStation("001-S2", 1, 10, "OPERATING");
        linkBikes(4);

        var outcomes = ConcurrentCalls.together(
                () -> placeTenantBikes.execute(DeviceTestConfig.ROOT, "001").getPlacedCount(),
                () -> placeBikes
                        .execute(PlaceBikesCommand.builder()
                                .operatorId(DeviceTestConfig.ROOT)
                                .bikeNos(List.of("001-000004", "001-000002", "001-000003", "001-000001"))
                                .placeType(PlaceType.STATION)
                                .stationId("001-S2")
                                .build())
                        .getPlacedCount());

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        // 목록 놓기는 이미 놓인 자전거도 옮기므로 어느 쪽이 먼저든 모두 S2에 있다
        assertThat(placedAt("001-S2")).isEqualTo(4);
        assertThat(placedAt("001-S1")).isZero();
    }

    private void moveToStation(String bikeNo, String stationId, int travelSeconds) {
        fixture.linked(bikeNo);
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(DeviceTestConfig.ROOT)
                .bikeNo(bikeNo)
                .operation(BikeOperation.MOVE)
                .destination(new Destination(DestinationType.STATION, stationId, null, null))
                .travelSeconds(travelSeconds)
                .build());
    }

    private void linkBikes(int count) {
        for (int i = 1; i <= count; i++) {
            fixture.linked("001-00000" + i);
        }
    }

    private int placedAt(String stationId) {
        return fixture.count("virtual_location WHERE station_id = '" + stationId + "'");
    }
}
