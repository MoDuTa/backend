package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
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
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/** F-RNT-20 5단계. 1.1km 떨어진 두 대여소가 운영 중이다. */
@CopyTest
class RequestBeaconChecksTest {

    private static final String S1 = "001-S1";
    private static final String S2 = "001-S2";
    private static final double AT_S1 = 37.5665;
    private static final double AT_S2 = 37.5765;
    private static final String NO_BEACON = "NO_BEACON";
    private static final String BEACON_UNKNOWN = "BEACON_UNKNOWN";

    @Autowired
    RequestBeaconChecks requestBeaconChecks;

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
        applyStationChange.execute(stationAt(S1, 1, "OPERATING", AT_S1), false);
        applyStationChange.execute(stationAt(S2, 1, "OPERATING", AT_S2), false);
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-16 비콘 없는 임시잠금이 1시간에 3건이면 점검을 요청하고 예외 목록에 올린다")
    void requestsForNoBeacon() {
        String first = deny(1, NO_BEACON, AT_S1, START);
        String second = deny(2, NO_BEACON, AT_S1, START.plusMinutes(5));
        runAt(START.plusMinutes(10));
        assertThat(events()).isEmpty();
        assertThat(fixture.count("anomaly")).isZero();

        String third = deny(2, NO_BEACON, AT_S1, START.plusMinutes(15));
        runAt(START.plusMinutes(20));

        assertThat(events()).singleElement().satisfies(event -> {
            assertThat(event.messageKey()).isEqualTo(S1);
            assertThat(event.payload()).isEqualTo(json("""
                    {"stationId":"001-S1","checkDate":"2026-12-24","faultKind":"NO_BEACON","caseCount":3,
                     "evidence":["%s","%s","%s"]}
                    """.formatted(first, second, third)));
        });
        Map<String, Object> notice = fixture.row("SELECT * FROM beacon_check_notice");
        assertThat(notice)
                .containsEntry("station_id", S1)
                .containsEntry("fault_kind", NO_BEACON)
                .containsEntry("case_count", 3);
        assertThat(json(notice.get("evidence").toString()))
                .isEqualTo(json("[\"%s\",\"%s\",\"%s\"]".formatted(first, second, third)));
        Map<String, Object> anomaly = fixture.row("SELECT * FROM anomaly");
        assertThat(anomaly)
                .containsEntry("anomaly_type", "BEACON_SUSPECT")
                .containsEntry("station_id", S1)
                .containsEntry("bike_no", null)
                .containsEntry("dedupe_key", "BEACON_SUSPECT:001-S1:NO_BEACON:2026-12-24")
                .containsEntry("status", "OPEN");
        assertThat(json(anomaly.get("evidence").toString())).isEqualTo(json("""
                {"faultKind":"NO_BEACON","judgementIds":["%s","%s","%s"],"bikeNos":["001-000001","001-000002"],
                 "lastJudgedAt":"2026-12-24T09:15:00+09:00"}
                """.formatted(first, second, third)));
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-16 비콘 확인 불가는 1시간에 2건이면 점검을 요청한다")
    void requestsForUnknownBeacon() {
        deny(1, BEACON_UNKNOWN, AT_S1, START);
        runAt(START.plusMinutes(10));
        assertThat(events()).isEmpty();

        deny(2, BEACON_UNKNOWN, AT_S1, START.plusMinutes(11));
        runAt(START.plusMinutes(20));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:BEACON_UNKNOWN:2");
    }

    @Test
    @DisplayName("F-RNT-20 5단계 두 종류를 합치거나 두 대여소를 합쳐 세지 않는다")
    void countsSeparately() {
        deny(1, NO_BEACON, AT_S1, START);
        deny(2, NO_BEACON, AT_S1, START);
        deny(3, BEACON_UNKNOWN, AT_S1, START);
        deny(4, NO_BEACON, AT_S2, START);
        deny(5, BEACON_UNKNOWN, AT_S2, START);

        runAt(START.plusMinutes(10));

        assertNothingFound();
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 1시간 안에 기준 건수가 모이지 않은 잠금은 세지 않는다")
    void ignoresSpreadLocks() {
        deny(1, NO_BEACON, AT_S1, START);
        deny(2, NO_BEACON, AT_S1, START.plusMinutes(30));
        deny(3, NO_BEACON, AT_S1, START.plusHours(1));
        runAt(START.plusMinutes(70));
        assertNothingFound();

        deny(4, NO_BEACON, AT_S1, START.plusMinutes(90).minusSeconds(1));
        runAt(START.plusMinutes(90));
        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 판정한 지 2시간이 넘은 잠금은 보지 않는다")
    void ignoresOldLocks() {
        denyThree(AT_S1, START);

        runAt(START.plusHours(2).plusSeconds(1));
        assertNothingFound();
        runAt(START.plusHours(2));
        assertThat(sent()).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-249 전날 잠갔어도 늦게 도착해 지금 판정했으면 오늘의 건으로 센다")
    void countsByJudgedAt() {
        for (int number = 1; number <= 3; number++) {
            WatchSetup.addDenial(
                    fixture.jdbc(), bikeNo(number), NO_BEACON, AT_S1, START.minusDays(1), START.plusMinutes(number));
        }

        runAt(START.plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-249 가운데 위치가 없거나 대여소에서 먼 잠금과 비콘이 까닭이 아닌 잠금은 세지 않는다")
    void ignoresUnrelatedLocks() {
        for (int number = 1; number <= 3; number++) {
            deny(number, NO_BEACON, AT_S1, START);
        }
        fixture.jdbc()
                .sql("UPDATE lock_judgement SET center_latitude = NULL, center_longitude = NULL, gps_usable_count = 2")
                .update();
        for (int number = 1; number <= 3; number++) {
            deny(number, NO_BEACON, AT_S1 + 0.001, START);
            deny(number, "OTHER_TENANT", AT_S1, START);
            deny(number, "STATION_CLOSED", AT_S1, START);
            deny(number, "GPS_TOO_FAR", AT_S1, START);
        }

        runAt(START.plusMinutes(10));

        assertNothingFound();
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAIT_INSTALL", "PAUSED", "CLOSED"})
    @DisplayName("F-RNT-20 5단계, D-RNT-249 운영 중이 아닌 대여소의 건으로 세지 않는다")
    void ignoresNotOperating(String status) {
        applyStationChange.execute(stationAt(S1, 2, status, AT_S1), false);
        denyThree(AT_S1, START);

        runAt(START.plusMinutes(10));

        assertNothingFound();
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-156 같은 대여소는 하루 한 번만 보내고 다음 날 다시 생기면 보낸다")
    void sendsOncePerDay() {
        denyThree(AT_S1, START);
        runAt(START.plusMinutes(10));
        runAt(START.plusMinutes(20));
        denyThree(AT_S1, START.plusHours(5));
        runAt(START.plusHours(5).plusMinutes(10));
        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("anomaly")).isOne();

        denyThree(AT_S1, START.plusDays(1));
        runAt(START.plusDays(1).plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3", "001-S1:2026-12-25:NO_BEACON:3");
        assertThat(fixture.count("anomaly")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 자정 전의 잠금은 자정이 지나 세어도 그 날짜의 건이고 다시 보내지 않는다")
    void keepsDateAcrossMidnight() {
        OffsetDateTime midnight = OffsetDateTime.parse("2026-12-25T00:00:00+09:00");
        deny(1, NO_BEACON, AT_S1, midnight.minusMinutes(20));
        deny(2, NO_BEACON, AT_S1, midnight.minusMinutes(15));
        deny(3, NO_BEACON, AT_S1, midnight.minusSeconds(1));

        runAt(midnight);
        runAt(midnight.plusMinutes(10));
        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");

        deny(4, NO_BEACON, AT_S1, midnight.plusMinutes(11));
        runAt(midnight.plusMinutes(20));
        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3", "001-S1:2026-12-25:NO_BEACON:4");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 두 종류의 가장 늦은 잠금이 자정으로 갈리면 날짜마다 하나씩 보낸다")
    void sendsKindsOfEachDate() {
        OffsetDateTime midnight = OffsetDateTime.parse("2026-12-25T00:00:00+09:00");
        denyThree(AT_S1, midnight.minusMinutes(5));
        deny(4, BEACON_UNKNOWN, AT_S1, midnight.minusMinutes(1));
        deny(5, BEACON_UNKNOWN, AT_S1, midnight.plusMinutes(1));

        runAt(midnight.plusMinutes(10));
        runAt(midnight.plusMinutes(20));

        assertThat(sent())
                .containsExactlyInAnyOrder("001-S1:2026-12-24:NO_BEACON:3", "001-S1:2026-12-25:BEACON_UNKNOWN:2");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-156 같은 날 다른 종류가 충족되면 이벤트 없이 예외 목록에만 남긴다")
    void leavesOtherKindInList() {
        denyThree(AT_S1, START);
        runAt(START.plusMinutes(10));

        deny(4, BEACON_UNKNOWN, AT_S1, START.plusMinutes(11));
        deny(5, BEACON_UNKNOWN, AT_S1, START.plusMinutes(12));
        runAt(START.plusMinutes(20));
        runAt(START.plusMinutes(30));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
        assertThat(anomalyKeys())
                .containsExactly(
                        "BEACON_SUSPECT:001-S1:BEACON_UNKNOWN:2026-12-24",
                        "BEACON_SUSPECT:001-S1:NO_BEACON:2026-12-24");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 한 번에 두 종류가 충족되면 기준 건수를 먼저 채운 종류를 보낸다")
    void sendsKindMetFirst() {
        // S1은 비콘 없음이 3분에 기준을 채우고 5분에 하나 더 생겼다. 비콘 확인 불가는 먼저 시작했지만 4분에 채웠다
        deny(1, BEACON_UNKNOWN, AT_S1, START);
        deny(2, NO_BEACON, AT_S1, START.plusMinutes(1));
        deny(3, NO_BEACON, AT_S1, START.plusMinutes(2));
        deny(4, NO_BEACON, AT_S1, START.plusMinutes(3));
        deny(5, BEACON_UNKNOWN, AT_S1, START.plusMinutes(4));
        deny(6, NO_BEACON, AT_S1, START.plusMinutes(5));
        // S2는 시각이 같아 판정 번호로 가린다
        deny(1, NO_BEACON, AT_S2, START);
        deny(2, NO_BEACON, AT_S2, START);
        deny(3, BEACON_UNKNOWN, AT_S2, START);
        deny(4, BEACON_UNKNOWN, AT_S2, START);
        deny(5, NO_BEACON, AT_S2, START);

        runAt(START.plusMinutes(10));

        assertThat(sent())
                .containsExactlyInAnyOrder("001-S1:2026-12-24:NO_BEACON:4", "001-S2:2026-12-24:BEACON_UNKNOWN:2");
        assertThat(fixture.count("anomaly")).isEqualTo(4);
    }

    @Test
    @DisplayName("F-RNT-20 5단계 한 대여소가 실패해도 나머지는 보내고, 실패한 곳은 이벤트도 남기지 않고 다음 회차에 보낸다")
    void continuesAfterFailure() {
        denyThree(AT_S1, START);
        denyThree(AT_S2, START);
        doThrow(new IllegalStateException("이상 건 저장 실패")).when(anomalies).insertIfAbsent(argThat(isAt(S1)));

        assertThatThrownBy(() -> runAt(START.plusMinutes(10))).hasMessage("이상 건 저장 실패");
        assertThat(sent()).containsExactly("001-S2:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("beacon_check_notice")).isOne();

        doCallRealMethod().when(anomalies).insertIfAbsent(argThat(isAt(S1)));
        runAt(START.plusMinutes(20));
        assertThat(sent()).containsExactlyInAnyOrder("001-S1:2026-12-24:NO_BEACON:3", "001-S2:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("anomaly")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 두 회차에 나뉘어 어느 쪽에서도 최근 1시간에 다 들지 않는 잠금도 1시간 안에 모였으면 찾는다")
    void findsLocksSplitBetweenRuns() {
        deny(1, NO_BEACON, AT_S1, START.plusMinutes(1));
        deny(2, NO_BEACON, AT_S1, START.plusMinutes(30));
        runAt(START.plusHours(1));
        assertNothingFound();

        deny(3, NO_BEACON, AT_S1, START.plusHours(1).plusSeconds(30));
        runAt(START.plusHours(1).plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 실패한 회차의 건은 그사이 1시간이 지나도 다음 회차에 같은 근거로 보낸다")
    void retriesAfterHourPassed() {
        String first = deny(1, NO_BEACON, AT_S1, START.plusMinutes(1));
        String second = deny(2, NO_BEACON, AT_S1, START.plusMinutes(30));
        String third = deny(3, NO_BEACON, AT_S1, START.plusMinutes(59));
        failOnceAt(START.plusHours(1));
        assertNothingFound();

        runAt(START.plusHours(1).plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
        assertThat(events().getFirst().payload().get("evidence"))
                .isEqualTo(json("[\"%s\",\"%s\",\"%s\"]".formatted(first, second, third)));
        assertThat(fixture.count("anomaly")).isOne();
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 자정 회차가 실패하고 새 잠금이 더해져도 전날 건은 전날 날짜로 보낸다")
    void keepsDateOfFailedRun() {
        OffsetDateTime midnight = OffsetDateTime.parse("2026-12-25T00:00:00+09:00");
        deny(1, NO_BEACON, AT_S1, midnight.minusMinutes(40));
        deny(2, NO_BEACON, AT_S1, midnight.minusMinutes(20));
        deny(3, NO_BEACON, AT_S1, midnight.minusMinutes(1));
        failOnceAt(midnight);
        assertNothingFound();

        deny(4, NO_BEACON, AT_S1, midnight.plusMinutes(5));
        runAt(midnight.plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3", "001-S1:2026-12-25:NO_BEACON:4");
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 전날 보낸 잠금을 새 잠금 하나와 합쳐 다음 날 건으로 보내지 않는다")
    void ignoresSentLocksOnNextDay() {
        OffsetDateTime midnight = OffsetDateTime.parse("2026-12-25T00:00:00+09:00");
        denyThree(AT_S1, midnight.minusMinutes(70));
        runAt(midnight.minusMinutes(60));
        deny(4, NO_BEACON, AT_S1, midnight.plusMinutes(5));

        runAt(midnight.plusMinutes(10));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("anomaly")).isOne();
    }

    @Test
    @DisplayName("F-RNT-20 5단계, D-RNT-250 앞선 잠금이 1시간 밖으로 나가도 처음 기준을 채운 때로 먼저 충족된 종류를 가린다")
    void keepsFirstMetKind() {
        // 비콘 없음은 40분에, 비콘 확인 불가는 50분에 기준을 채웠다. 65분의 잠금까지 1시간에는 20분부터만 든다
        deny(1, NO_BEACON, AT_S1, START);
        deny(2, NO_BEACON, AT_S1, START.plusMinutes(20));
        deny(3, NO_BEACON, AT_S1, START.plusMinutes(40));
        deny(4, BEACON_UNKNOWN, AT_S1, START.plusMinutes(45));
        deny(5, BEACON_UNKNOWN, AT_S1, START.plusMinutes(50));
        deny(6, NO_BEACON, AT_S1, START.plusMinutes(65));

        runAt(START.plusMinutes(70));

        assertThat(sent()).containsExactly("001-S1:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("anomaly")).isEqualTo(2);
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-20 5단계, D-RNT-140 두 pod가 함께 돌아도 점검 필요는 대여소마다 한 번, 이상 건은 종류마다 한 건이다")
    void requestsOnceTogether() {
        denyThree(AT_S1, START);
        deny(4, BEACON_UNKNOWN, AT_S1, START);
        deny(5, BEACON_UNKNOWN, AT_S1, START);
        denyThree(AT_S2, START);
        clock.advance(Duration.ofMinutes(10));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> {
            requestBeaconChecks.execute();
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(sent()).containsExactlyInAnyOrder("001-S1:2026-12-24:NO_BEACON:3", "001-S2:2026-12-24:NO_BEACON:3");
        assertThat(fixture.count("beacon_check_notice")).isEqualTo(2);
        assertThat(fixture.count("anomaly")).isEqualTo(3);
    }

    /** 이 회차에는 S1의 이상 건 저장이 실패한다. */
    private void failOnceAt(OffsetDateTime now) {
        doThrow(new IllegalStateException("이상 건 저장 실패")).when(anomalies).insertIfAbsent(argThat(isAt(S1)));
        assertThatThrownBy(() -> runAt(now)).hasMessage("이상 건 저장 실패");
        doCallRealMethod().when(anomalies).insertIfAbsent(argThat(isAt(S1)));
    }

    private static ArgumentMatcher<Anomaly> isAt(String stationId) {
        return anomaly -> anomaly != null && stationId.equals(anomaly.stationId());
    }

    private String deny(int number, String reason, double latitude, OffsetDateTime judgedAt) {
        return WatchSetup.addDenial(fixture.jdbc(), bikeNo(number), reason, latitude, judgedAt);
    }

    private void denyThree(double latitude, OffsetDateTime judgedAt) {
        for (int number = 1; number <= 3; number++) {
            deny(number, NO_BEACON, latitude, judgedAt);
        }
    }

    private void runAt(OffsetDateTime now) {
        clock.moveTo(now.toZonedDateTime());
        requestBeaconChecks.execute();
    }

    private List<OutboxEvents.Saved> events() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-09");
    }

    /** 보낸 점검을 {@code 대여소:기준일:종류:건수}로 */
    private List<String> sent() {
        return events().stream()
                .map(OutboxEvents.Saved::payload)
                .map(payload -> String.join(
                        ":",
                        text(payload, "stationId"),
                        text(payload, "checkDate"),
                        text(payload, "faultKind"),
                        String.valueOf(payload.get("caseCount").asInt())))
                .toList();
    }

    private static String text(JsonNode payload, String field) {
        return payload.get(field).asString();
    }

    private List<String> anomalyKeys() {
        return fixture.texts("SELECT dedupe_key FROM anomaly ORDER BY dedupe_key");
    }

    private void assertNothingFound() {
        assertThat(events()).isEmpty();
        assertThat(fixture.count("beacon_check_notice")).isZero();
        assertThat(fixture.count("anomaly")).isZero();
    }
}
