package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.device.TestKeys;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class ReconcileCopiesTest {

    private static final String BIKE = "001-000001";
    private static final String STATION = "001-S1";
    private static final VersionPage EMPTY = new VersionPage(Map.of(), null);

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    MovableClock clock;

    @MockitoBean
    BikePort bikePort;

    @MockitoBean
    StationPort stationPort;

    @BeforeEach
    void firstEvents() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        fixture.changeStation(STATION, 1, 5, "OPERATING", "001-B1");
        fixture.changeBike(BIKE, 3, null);
        when(bikePort.listVersions(anyString(), any())).thenReturn(EMPTY);
        when(stationPort.listVersions(anyString(), any())).thenReturn(EMPTY);
        // 1분마다 도는 대조가 지자체마다 첫 대조 시각을 정해 둔다
        reconcileCopies.execute();
    }

    @Test
    @DisplayName("F-SIM-11 5단계 D-SIM-45 이벤트를 한 번도 받지 못한 지자체도 배포 설정에 있으면 대조해 자전거와 대여소를 채운다")
    void reconcilesTenantWithoutEvents() {
        when(bikePort.listVersions("002", null)).thenReturn(new VersionPage(Map.of("002-000001", 1L), null));
        when(bikePort.getSnapshots("002", List.of("002-000001")))
                .thenReturn(List.of(DeviceFixture.bike("002-000001", 1, null)));
        when(stationPort.listVersions("002", null)).thenReturn(new VersionPage(Map.of("002-S1", 4L), null));
        when(stationPort.getSnapshots("002", List.of("002-S1")))
                .thenReturn(List.of(DeviceFixture.station("002-S1", 4, 7, "OPERATING", "002-B1")));
        clock.moveTo(ZonedDateTime.parse("2026-12-25T02:02:00+09:00[Asia/Seoul]"));

        assertThat(reconcileCopies.execute()).isEqualTo(4);

        assertThat(fixture.count("bike_copy WHERE bike_no = '002-000001'")).isOne();
        assertThat(fixture.count("virtual_beacon WHERE beacon_id = '002-B1' AND status = 'INSTALLED'"))
                .isOne();
        assertThat(fixture.count("copy_sync WHERE tenant_id = '002' AND last_synced_at IS NOT NULL"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-SIM-11 5단계 D-SIM-45 대조 기록은 지자체마다 첫 대조 시각으로 만들고, 이미 있는 기록은 바꾸지 않는다")
    void createsSyncsOnce() {
        List<Map<String, Object>> created = syncs();
        assertThat(created)
                .extracting(sync -> sync.get("tenant_id") + " " + sync.get("source") + " " + sync.get("next_at"))
                .containsExactly(
                        "001 BIKE 12-25 02:01",
                        "001 STATION 12-25 02:01",
                        "002 BIKE 12-25 02:02",
                        "002 STATION 12-25 02:02");

        clock.moveTo(ZonedDateTime.parse("2026-12-24T10:00:00+09:00[Asia/Seoul]"));
        assertThat(reconcileCopies.execute()).isZero();

        assertThat(syncs()).isEqualTo(created);
    }

    @Test
    @DisplayName("F-SIM-11 5단계 대조 시각 전에는 원본을 부르지 않는다")
    void waitsForSchedule() {
        clock.moveTo(ZonedDateTime.parse("2026-12-25T02:00:59+09:00[Asia/Seoul]"));

        assertThat(reconcileCopies.execute()).isZero();

        verify(bikePort, never()).listVersions(anyString(), any());
    }

    @Test
    @DisplayName("F-SIM-11 5단계 사본이 없거나 낮은 것만 원본에서 받아 이벤트와 같이 반영한다")
    void fillsMissedChanges() {
        TestKeys keys = TestKeys.create();
        fixture.load(keys);
        moveToSchedule();
        when(bikePort.listVersions("001", null)).thenReturn(new VersionPage(Map.of(BIKE, 3L), "next"));
        when(bikePort.listVersions("001", "next")).thenReturn(new VersionPage(Map.of("001-000002", 1L), null));
        when(bikePort.getSnapshots("001", List.of("001-000002")))
                .thenReturn(List.of(DeviceFixture.bike("001-000002", 1, keys)));
        when(stationPort.listVersions("001", null)).thenReturn(new VersionPage(Map.of(STATION, 2L), null));
        when(stationPort.getSnapshots("001", List.of(STATION)))
                .thenReturn(List.of(DeviceFixture.station(STATION, 2, 9, "OPERATING", "001-B2")));

        assertThat(reconcileCopies.execute()).isEqualTo(2);

        verify(bikePort, times(1)).getSnapshots(anyString(), anyList());
        assertThat(fixture.bikeOf(keys)).isEqualTo("001-000002");
        assertThat(fixture.count("station_copy WHERE capacity = 9 AND station_version = 2"))
                .isOne();
        assertThat(fixture.count("virtual_beacon WHERE beacon_id = '001-B2' AND status = 'INSTALLED'"))
                .isOne();
        assertThat(sync("BIKE")).containsEntry("fail_count", 0);
        assertThat(time("BIKE", "last_synced_at")).isEqualTo("2026-12-25T02:01:00+09:00");
        assertThat(time("BIKE", "next_sync_at")).isEqualTo("2026-12-26T02:01:00+09:00");
    }

    @Test
    @DisplayName("F-SIM-11 5단계 상세는 200건씩 나눠 묻는다")
    void splitsSnapshots() {
        moveToSchedule();
        Map<String, Long> versions = new TreeMap<>();
        for (int i = 1; i <= 401; i++) {
            versions.put("001-%06d".formatted(i), 9L);
        }
        when(bikePort.listVersions("001", null)).thenReturn(new VersionPage(versions, null));

        reconcileCopies.execute();

        verify(bikePort, times(3)).getSnapshots(anyString(), anyList());
        assertThat(sync("BIKE")).containsEntry("fail_count", 0);
    }

    @Test
    @DisplayName("F-SIM-11 E4 한 원본의 대조가 실패하면 1시간 뒤에 다시 하고 나머지는 계속한다. 성공하면 실패 수를 지운다")
    void retriesAfterHour() {
        moveToSchedule();
        when(bikePort.listVersions("001", null)).thenThrow(new IllegalStateException("응답 없음"));

        assertThat(reconcileCopies.execute()).isEqualTo(2);

        assertThat(sync("BIKE")).containsEntry("fail_count", 1).containsEntry("last_synced_at", null);
        assertThat(time("BIKE", "next_sync_at")).isEqualTo("2026-12-25T03:01:00+09:00");
        assertThat(sync("STATION")).containsEntry("fail_count", 0);
        assertThat(time("STATION", "next_sync_at")).isEqualTo("2026-12-26T02:01:00+09:00");

        // 002의 대조는 001의 실패와 상관없이 제때 한다
        clock.moveTo(ZonedDateTime.parse("2026-12-25T02:02:00+09:00[Asia/Seoul]"));
        assertThat(reconcileCopies.execute()).isEqualTo(2);

        clock.moveTo(ZonedDateTime.parse("2026-12-25T03:01:00+09:00[Asia/Seoul]"));
        doReturn(EMPTY).when(bikePort).listVersions("001", null);
        assertThat(reconcileCopies.execute()).isOne();
        assertThat(sync("BIKE")).containsEntry("fail_count", 0);
        assertThat(time("BIKE", "next_sync_at")).isEqualTo("2026-12-26T02:01:00+09:00");
    }

    @Test
    @DisplayName("F-SIM-11 E4 원본이 같은 커서를 되풀이하면 끝없이 돌지 않고 실패로 둔다")
    void stopsOnRepeatedCursor() {
        moveToSchedule();
        when(bikePort.listVersions(anyString(), any())).thenReturn(new VersionPage(Map.of(), "same"));

        reconcileCopies.execute();

        assertThat(sync("BIKE")).containsEntry("fail_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-SIM-11 5단계 두 pod가 함께 돌아도 한 지자체의 대조는 한 번만 한다")
    void reconcilesOnce() {
        moveToSchedule();

        var outcomes = ConcurrentCalls.twice(reconcileCopies::execute);

        assertThat(outcomes.stream().mapToInt(outcome -> outcome.value()).sum()).isEqualTo(2);
        verify(bikePort, times(1)).listVersions("001", null);
        verify(stationPort, times(1)).listVersions("001", null);
    }

    private void moveToSchedule() {
        clock.moveTo(ZonedDateTime.parse("2026-12-25T02:01:00+09:00[Asia/Seoul]"));
    }

    private List<Map<String, Object>> syncs() {
        return fixture.jdbc()
                .sql("SELECT *, to_char(next_sync_at AT TIME ZONE 'Asia/Seoul', 'MM-DD HH24:MI') AS next_at"
                        + " FROM copy_sync ORDER BY tenant_id, source")
                .query()
                .listOfRows();
    }

    private Map<String, Object> sync(String source) {
        return fixture.jdbc()
                .sql("SELECT * FROM copy_sync WHERE tenant_id = '001' AND source = ?")
                .param(source)
                .query()
                .singleRow();
    }

    private @Nullable String time(String source, String column) {
        return fixture.jdbc()
                .sql("SELECT " + column + " FROM copy_sync WHERE tenant_id = '001' AND source = ?")
                .param(source)
                .query(OffsetDateTime.class)
                .single()
                .withOffsetSameInstant(ZoneOffset.ofHours(9))
                .toString()
                .replaceFirst("T(\\d\\d:\\d\\d)\\+", "T$1:00+");
    }
}
