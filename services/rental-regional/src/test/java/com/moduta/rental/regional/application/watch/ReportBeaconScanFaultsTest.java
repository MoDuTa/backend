package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static com.moduta.rental.regional.application.watch.WatchSetup.bikeNo;
import static com.moduta.rental.regional.application.watch.WatchSetup.stationAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.domain.anomaly.Anomaly;
import com.moduta.rental.regional.domain.anomaly.AnomalyRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** F-RNT-20 6단계. 1.1km씩 떨어진 네 대여소가 운영 중이고, 12월 25일 03:00에 24일의 잠금을 본다. */
@CopyTest
class ReportBeaconScanFaultsTest {

    private static final OffsetDateTime DAY = OffsetDateTime.parse("2026-12-24T00:00:00+09:00");
    private static final OffsetDateTime RUN_AT = DAY.plusDays(1).plusHours(3);
    private static final double[] LATITUDES = {37.5665, 37.5765, 37.5865, 37.5965};

    @Autowired
    ReportBeaconScanFaults reportBeaconScanFaults;

    @Autowired
    ApplyStationChange applyStationChange;

    @MockitoSpyBean
    AnomalyRepository anomalies;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void placeStations() {
        for (int station = 1; station <= LATITUDES.length; station++) {
            applyStationChange.execute(stationAt("001-S" + station, 1, "OPERATING", LATITUDES[station - 1]), false);
        }
    }

    @Test
    @DisplayName("F-RNT-20 6단계, D-RNT-61 하루에 서로 다른 대여소 세 곳에서 비콘 없이 잠기면 예외 목록에 한 번 올린다")
    void reportsThreeStations() {
        String first = lockAt(1, 2, DAY);
        lockAt(1, 2, DAY.plusHours(1));
        String second = lockAt(1, 1, DAY.plusHours(8));
        String third = lockAt(1, 3, DAY.plusDays(1).minusSeconds(1));

        runAt(RUN_AT);
        runAt(RUN_AT);

        Map<String, Object> anomaly = fixture.row("SELECT * FROM anomaly");
        assertThat(anomaly)
                .containsEntry("anomaly_type", "BEACON_SCAN_FAULT")
                .containsEntry("bike_no", bikeNo(1))
                .containsEntry("station_id", null)
                .containsEntry("dedupe_key", "BEACON_SCAN_FAULT:001-000001:2026-12-24")
                .containsEntry("status", "OPEN");
        assertThat(json(anomaly.get("evidence").toString())).isEqualTo(json("""
                {"date":"2026-12-24","stationIds":["001-S2","001-S1","001-S3"],"judgementIds":["%s","%s","%s"]}
                """.formatted(first, second, third)));
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-20 6단계, D-RNT-251 대여소가 두 곳뿐이거나, 다른 자전거이거나, 날짜가 갈리면 올리지 않는다")
    void ignoresFewerStations() {
        // 1번은 세 번 잠겼지만 두 곳이다
        lockAt(1, 1, DAY.plusHours(8));
        lockAt(1, 1, DAY.plusHours(9));
        lockAt(1, 2, DAY.plusHours(10));
        // 2번은 세 곳이지만 자정을 넘겼다
        lockAt(2, 1, DAY.minusSeconds(1));
        lockAt(2, 2, DAY);
        lockAt(2, 3, DAY.plusHours(1));
        // 3번은 세 곳 가운데 하나가 비콘 확인 불가다
        lockAt(3, 1, DAY.plusHours(8));
        lockAt(3, 2, DAY.plusHours(9));
        WatchSetup.addDenial(fixture.jdbc(), bikeNo(3), "BEACON_UNKNOWN", LATITUDES[2], DAY.plusHours(10));

        runAt(RUN_AT);

        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-20 6단계, D-RNT-251 전날과 그 전날을 보고, 오늘과 사흘 전은 보지 않는다")
    void looksAtTwoDays() {
        for (int daysAgo = 0; daysAgo <= 3; daysAgo++) {
            OffsetDateTime day = DAY.plusDays(1).minusDays(daysAgo);
            for (int station = 1; station <= 3; station++) {
                lockAt(1, station, day.plusHours(station - 1));
            }
        }

        runAt(RUN_AT);

        assertThat(keys())
                .containsExactly("BEACON_SCAN_FAULT:001-000001:2026-12-23", "BEACON_SCAN_FAULT:001-000001:2026-12-24");
    }

    @Test
    @DisplayName("F-RNT-20 6단계 한 대가 실패해도 나머지는 올리고, 실패한 자전거는 다음 날 회차에 올린다")
    void continuesAfterFailure() {
        for (int bike = 1; bike <= 2; bike++) {
            for (int station = 1; station <= 3; station++) {
                lockAt(bike, station, DAY.plusHours(station));
            }
        }
        doThrow(new IllegalStateException("이상 건 저장 실패")).when(anomalies).insertIfAbsent(argThat(isOf(bikeNo(1))));

        assertThatThrownBy(() -> runAt(RUN_AT)).hasMessage("이상 건 저장 실패");
        assertThat(keys()).containsExactly("BEACON_SCAN_FAULT:001-000002:2026-12-24");

        doCallRealMethod().when(anomalies).insertIfAbsent(argThat(isOf(bikeNo(1))));
        runAt(RUN_AT.plusDays(1));
        assertThat(keys())
                .containsExactly("BEACON_SCAN_FAULT:001-000001:2026-12-24", "BEACON_SCAN_FAULT:001-000002:2026-12-24");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20 6단계, D-RNT-140 두 pod가 함께 돌아도 자전거와 날짜마다 한 건이다")
    void reportsOnceTogether() {
        for (int station = 1; station <= 4; station++) {
            lockAt(1, station, DAY.plusHours(station));
        }
        clock.moveTo(RUN_AT.toZonedDateTime());

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> {
            reportBeaconScanFaults.execute();
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.count("anomaly")).isOne();
    }

    private static ArgumentMatcher<Anomaly> isOf(String bikeNo) {
        return anomaly -> anomaly != null && bikeNo.equals(anomaly.bikeNo());
    }

    private String lockAt(int bike, int station, OffsetDateTime judgedAt) {
        return WatchSetup.addDenial(fixture.jdbc(), bikeNo(bike), "NO_BEACON", LATITUDES[station - 1], judgedAt);
    }

    private void runAt(OffsetDateTime now) {
        clock.moveTo(now.toZonedDateTime());
        reportBeaconScanFaults.execute();
    }

    private List<String> keys() {
        return fixture.texts("SELECT dedupe_key FROM anomaly ORDER BY dedupe_key");
    }
}
