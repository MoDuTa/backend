package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.rental.regional.application.device.TestDevice;
import com.moduta.rental.regional.application.rent.RentScenario;
import com.moduta.rental.regional.application.rent.RentTest;
import com.moduta.rental.regional.application.ride.RideScenario;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** F-RNT-03이 남긴 잠금 판정을 F-RNT-20 5단계가 그대로 세는지 본다. 판정을 직접 넣는 시험은 다른 클래스에 있다. */
@RentTest
class BeaconCheckFlowTest {

    @Autowired
    RequestBeaconChecks requestBeaconChecks;

    @Autowired
    RentScenario rents;

    @Autowired
    RideScenario rides;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    private TestDevice device;
    private String id;

    @BeforeEach
    void ride() {
        device = rents.prepare();
        id = rides.ride(device);
    }

    @Test
    @DisplayName("F-RNT-20 5단계 비콘을 못 찾아 반납하지 못한 잠금이 세 번이면 그 판정들을 근거로 점검을 요청한다")
    void requestsFromRealJudgements() {
        rides.send(device, rides.lockedElsewhere(2, id));
        clock.advance(Duration.ofMinutes(5));
        rides.send(device, rides.unlocked(3, id), rides.lockedElsewhere(4, id));
        clock.advance(Duration.ofMinutes(5));
        requestBeaconChecks.execute();
        assertThat(rides.payloads("EV-RNT-09")).isEmpty();

        rides.send(device, rides.unlocked(5, id), rides.lockedElsewhere(6, id));
        clock.advance(Duration.ofMinutes(5));
        requestBeaconChecks.execute();

        assertThat(rides.lockResults()).hasSize(3).containsOnly("TEMP_LOCKED:NO_BEACON");
        List<JsonNode> sent = rides.payloads("EV-RNT-09");
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().get("stationId").asString()).isEqualTo(STATION);
        assertThat(sent.getFirst().get("faultKind").asString()).isEqualTo("NO_BEACON");
        assertThat(sent.getFirst().get("checkDate").asString()).isEqualTo("2026-12-24");
        assertThat(sent.getFirst().get("evidence").valueStream().map(JsonNode::asString))
                .containsExactlyElementsOf(judgementIds());
    }

    @Test
    @DisplayName("F-RNT-20 5단계 설치되지 않은 비콘이라 반납하지 못한 잠금이 두 번이면 비콘 확인 불가로 점검을 요청한다")
    void requestsForUnknownBeacon() {
        rides.placeReturnStation(2, "OPERATING");
        rides.send(device, rides.locked(2, id), rides.unlocked(3, id), rides.locked(4, id));
        clock.advance(Duration.ofMinutes(5));

        requestBeaconChecks.execute();

        assertThat(rides.lockResults()).hasSize(2).containsOnly("TEMP_LOCKED:BEACON_UNKNOWN");
        assertThat(rides.payloads("EV-RNT-09"))
                .singleElement()
                .satisfies(sent -> assertThat(sent.get("faultKind").asString()).isEqualTo("BEACON_UNKNOWN"));
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-249 뒤 사건보다 늦게 온 잠금은 기록만 했으므로 세지 않는다")
    void ignoresStaleLock() {
        rides.send(device, rides.lockedElsewhere(2, id));
        rides.send(device, rides.unlocked(5, id), rides.lockedElsewhere(6, id));
        rides.send(device, rides.lockedElsewhere(4, id));
        clock.advance(Duration.ofMinutes(5));

        requestBeaconChecks.execute();

        assertThat(rides.lockResults())
                .containsExactlyInAnyOrder("TEMP_LOCKED:NO_BEACON", "TEMP_LOCKED:NO_BEACON", "RECORDED");
        assertThat(rides.payloads("EV-RNT-09")).isEmpty();
    }

    private List<String> judgementIds() {
        return jdbc.sql("SELECT judgement_id::text FROM lock_judgement ORDER BY judgement_id")
                .query(String.class)
                .list();
    }
}
