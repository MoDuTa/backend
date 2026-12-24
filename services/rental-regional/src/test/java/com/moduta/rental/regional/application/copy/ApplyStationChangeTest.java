package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class ApplyStationChangeTest {

    private static final String OTHER_STATION = "001-S2";

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-26 1·2단계 큰 버전일 때만 대여소의 값과 비콘 목록을 함께 바꾼다")
    void appliesOnlyNewer() {
        assertThat(applyStationChange
                        .execute(station(STATION, 2, "OPERATING", "001-B1", "001-B2"), false)
                        .isApplied())
                .isTrue();
        assertThat(applyStationChange
                        .execute(station(STATION, 2, "CLOSED", "001-B9"), false)
                        .isApplied())
                .isFalse();
        assertThat(applyStationChange
                        .execute(station(STATION, 1, "CLOSED"), false)
                        .isApplied())
                .isFalse();

        assertThat(fixture.row("SELECT * FROM station_copy"))
                .containsEntry("station_version", 2L)
                .containsEntry("status", "OPERATING");
        assertThat(beaconsOf(STATION)).containsExactly("001-B1", "001-B2");

        assertThat(applyStationChange
                        .execute(station(STATION, 3, "PAUSED", "001-B2", "001-B3"), false)
                        .isApplied())
                .isTrue();
        assertThat(beaconsOf(STATION)).containsExactly("001-B2", "001-B3");
        assertThat(fixture.row("SELECT * FROM station_copy")).containsEntry("status", "PAUSED");
    }

    @Test
    @DisplayName("ERD 3.27 옮긴 비콘의 설치가 옛 대여소의 철거보다 먼저 와도 새 대여소에 남는다")
    void movesBeacon() {
        applyStationChange.execute(station(STATION, 1, "OPERATING", "001-B1"), false);

        applyStationChange.execute(station(OTHER_STATION, 1, "OPERATING", "001-B1"), false);
        applyStationChange.execute(station(STATION, 2, "OPERATING"), false);

        assertThat(beaconsOf(OTHER_STATION)).containsExactly("001-B1");
        assertThat(beaconsOf(STATION)).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-180 뒤바뀐 이벤트로 빠진 비콘은 원본에 바로 물은 값으로 같은 버전이어도 다시 붙인다")
    void restoresLostBeacon() {
        applyStationChange.execute(station(OTHER_STATION, 5, "OPERATING", "001-B1"), false);
        applyStationChange.execute(station(STATION, 1, "OPERATING", "001-B1"), false);
        applyStationChange.execute(station(STATION, 2, "OPERATING"), false);
        assertThat(beaconsOf(OTHER_STATION)).isEmpty();

        assertThat(applyStationChange
                        .execute(station(OTHER_STATION, 5, "OPERATING", "001-B1"), true)
                        .isApplied())
                .isTrue();
        assertThat(beaconsOf(OTHER_STATION)).containsExactly("001-B1");

        assertThat(applyStationChange
                        .execute(station(OTHER_STATION, 4, "OPERATING"), true)
                        .isApplied())
                .isFalse();
        assertThat(beaconsOf(OTHER_STATION)).containsExactly("001-B1");
    }

    @RepeatedTest(20)
    @DisplayName("ERD 3.27 두 대여소가 비콘을 맞바꾼 변경을 함께 반영해도 서로 기다리다 멈추지 않는다")
    void swapsBeacons() {
        applyStationChange.execute(station(STATION, 1, "OPERATING", "001-B1", "001-B2"), false);
        applyStationChange.execute(station(OTHER_STATION, 1, "OPERATING", "001-B3", "001-B4"), false);

        var outcomes = ConcurrentCalls.together(
                () -> applyStationChange.execute(station(STATION, 2, "OPERATING", "001-B3", "001-B4"), false),
                () -> applyStationChange.execute(station(OTHER_STATION, 2, "OPERATING", "001-B1", "001-B2"), false));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(beaconsOf(STATION)).containsExactly("001-B3", "001-B4");
        assertThat(beaconsOf(OTHER_STATION)).containsExactly("001-B1", "001-B2");
    }

    private List<String> beaconsOf(String stationId) {
        return fixture.texts("SELECT beacon_id FROM station_beacon_copy WHERE station_id = '%s' ORDER BY beacon_id"
                .formatted(stationId));
    }
}
