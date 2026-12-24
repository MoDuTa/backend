package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class ApplyStationChangeTest {

    private static final String STATION = "001-S1";
    private static final String OTHER_STATION = "001-S2";

    @Autowired
    DeviceFixture fixture;

    @Test
    @DisplayName("F-SIM-11 3단계 대여소 사본을 만들고, 그 지자체의 대조 기록이 없으면 함께 만든다")
    void copiesStation() {
        fixture.changeStation(STATION, 7, 12, "OPERATING");

        assertThat(fixture.jdbc().sql("SELECT * FROM station_copy").query().singleRow())
                .containsEntry("station_id", STATION)
                .containsEntry("tenant_id", "001")
                .containsEntry("latitude", new BigDecimal("37.5665000"))
                .containsEntry("longitude", new BigDecimal("126.9780000"))
                .containsEntry("status", "OPERATING")
                .containsEntry("capacity", 12)
                .containsEntry("station_version", 7L);
        assertThat(fixture.jdbc()
                        .sql("SELECT source || ' ' || to_char(next_sync_at AT TIME ZONE 'Asia/Seoul', 'MM-DD HH24:MI')"
                                + " FROM copy_sync ORDER BY source")
                        .query(String.class)
                        .list())
                .containsExactly("BIKE 12-25 02:01", "STATION 12-25 02:01");
    }

    @Test
    @DisplayName("F-SIM-11 4단계 목록의 비콘을 만들고, 빠진 비콘은 철거로 바꾸고, 다시 온 비콘은 설치로 되돌린다")
    void replacesBeacons() {
        fixture.changeStation(STATION, 1, 5, "OPERATING", "001-B1", "001-B2");
        assertThat(beacons()).containsExactly("001-B1 001-S1 INSTALLED", "001-B2 001-S1 INSTALLED");

        fixture.changeStation(STATION, 2, 5, "OPERATING", "001-B2", "001-B3");
        assertThat(beacons())
                .containsExactly("001-B1 001-S1 REMOVED", "001-B2 001-S1 INSTALLED", "001-B3 001-S1 INSTALLED");

        fixture.changeStation(STATION, 3, 5, "OPERATING", "001-B1");
        assertThat(beacons())
                .containsExactly("001-B1 001-S1 INSTALLED", "001-B2 001-S1 REMOVED", "001-B3 001-S1 REMOVED");

        fixture.changeStation(STATION, 4, 5, "CLOSED");
        assertThat(beacons()).allMatch(beacon -> beacon.endsWith("REMOVED"));
    }

    @Test
    @DisplayName("F-SIM-11 4단계 다른 대여소로 옮긴 비콘은 새 대여소의 것이 된다")
    void movesBeacon() {
        fixture.changeStation(STATION, 1, 5, "OPERATING", "001-B1");
        fixture.changeStation(STATION, 2, 5, "OPERATING");

        fixture.changeStation(OTHER_STATION, 3, 5, "OPERATING", "001-B1");

        assertThat(beacons()).containsExactly("001-B1 001-S2 INSTALLED");
    }

    @Test
    @DisplayName("F-SIM-11 E2 이미 반영한 버전이거나 더 낮은 버전이면 대여소와 비콘을 모두 그대로 둔다")
    void ignoresOldVersion() {
        fixture.changeStation(STATION, 5, 12, "OPERATING", "001-B1");

        fixture.changeStation(STATION, 5, 3, "PAUSED", "001-B2");
        fixture.changeStation(STATION, 4, 3, "PAUSED");

        assertThat(beacons()).containsExactly("001-B1 001-S1 INSTALLED");
        assertThat(fixture.count("station_copy WHERE capacity = 12 AND status = 'OPERATING'"))
                .isOne();
    }

    @RepeatedTest(20)
    @DisplayName("F-SIM-11 E2 같은 대여소의 두 버전이 동시에 와도 큰 버전의 비콘 목록만 남는다")
    void keepsLatestVersion() {
        var outcomes = ConcurrentCalls.together(() -> change(1, "001-B1", "001-B2"), () -> change(2, "001-B2"));

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(beacons()).contains("001-B2 001-S1 INSTALLED").doesNotContain("001-B1 001-S1 INSTALLED");
        assertThat(fixture.count("station_copy WHERE station_version = 2")).isOne();
    }

    private int change(long version, String... beaconIds) {
        fixture.changeStation(STATION, version, 5, "OPERATING", beaconIds);
        return 1;
    }

    private List<String> beacons() {
        return fixture.jdbc()
                .sql("SELECT beacon_id || ' ' || station_id || ' ' || status FROM virtual_beacon ORDER BY beacon_id")
                .query(String.class)
                .list();
    }
}
