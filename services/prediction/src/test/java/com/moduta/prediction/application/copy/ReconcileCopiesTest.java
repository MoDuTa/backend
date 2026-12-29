package com.moduta.prediction.application.copy;

import static com.moduta.prediction.PredictionTestConfig.START;
import static com.moduta.prediction.PredictionTestConfig.STATION;
import static com.moduta.prediction.PredictionTestConfig.station;
import static com.moduta.prediction.PredictionTestConfig.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.application.port.VersionPage;
import com.moduta.prediction.domain.copy.StationSnapshot;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class ReconcileCopiesTest {

    private static final IllegalStateException NO_RESPONSE = new IllegalStateException("응답 없음");

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    StationPort stationPort;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    Rows rows;

    /** 원본에 대여소가 없고 지자체는 활성이다. */
    @BeforeEach
    void emptySources() {
        when(stationPort.listVersions(null)).thenReturn(page(Map.of()));
        when(tenantPort.getStatus()).thenReturn(tenant(3, "ACTIVE"));
    }

    @Test
    @DisplayName("F-PRD-07 1~4단계 없거나 버전이 낮은 대여소만 받아 고치고, 지자체 사본도 채워 대조 기록을 남긴다")
    void fillsMissing() {
        applyStationChange.execute(station("001-S1", 2, "WAIT_INSTALL"));
        applyStationChange.execute(station("001-S2", 5, "OPERATING"));
        when(stationPort.listVersions(null))
                .thenReturn(new VersionPage(Map.of("001-S1", 3L, "001-S2", 5L), "001-S2", 0));
        when(stationPort.listVersions("001-S2")).thenReturn(page(Map.of("001-S3", 1L)));
        when(stationPort.getSnapshots(List.of("001-S1", "001-S3")))
                .thenReturn(List.of(station("001-S1", 3, "OPERATING"), station("001-S3", 1, "CLOSED")));

        reconcileCopies.execute();

        verify(stationPort, times(1)).getSnapshots(anyList());
        assertThat(
                        rows.texts(
                                "SELECT station_id || ':' || station_version || ':' || station_name FROM station_copy ORDER BY 1"))
                .containsExactly("001-S1:3:대여소 3", "001-S2:5:대여소 5", "001-S3:1:대여소 1");
        assertThat(rows.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ACTIVE");
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 2 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 3단계 상세는 500곳씩 나눠 묻는다(API-STN-16)")
    void splitsSnapshots() {
        Map<String, Long> versions = versions(501);
        when(stationPort.listVersions(null)).thenReturn(page(versions));
        when(stationPort.getSnapshots(anyList())).thenAnswer(call -> snapshots(call.getArgument(0)));

        reconcileCopies.execute();

        verify(stationPort, times(2)).getSnapshots(anyList());
        assertThat(rows.count("station_copy")).isEqualTo(501);
    }

    @Test
    @DisplayName("F-PRD-07 하루에 한 번만 대조하고, 다음 날 다시 한다. 다를 것이 없으면 상세를 묻지 않는다")
    void runsOnceADay() {
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(5));
        reconcileCopies.execute();
        verify(stationPort, times(1)).listVersions(null);

        clock.advance(Duration.ofHours(19));
        reconcileCopies.execute();

        verify(stationPort, times(2)).listVersions(null);
        verify(stationPort, never()).getSnapshots(anyList());
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 0 FIXED", "2026-12-30 1 SUCCEEDED 0 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E1 station이 응답하지 않으면 사본을 그대로 쓰고 지자체 사본은 맞춘 뒤, 1시간 뒤에 다시 한다")
    void retriesAfterAnHour() {
        applyStationChange.execute(station(STATION, 2, "OPERATING"));
        when(stationPort.listVersions(null)).thenThrow(NO_RESPONSE);

        reconcileCopies.execute();
        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 2L);
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 0 FIXED");

        clock.advance(Duration.ofMinutes(59));
        reconcileCopies.execute();
        verify(stationPort, times(1)).listVersions(null);

        doReturn(page(Map.of(STATION, 2L))).when(stationPort).listVersions(null);
        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 0 FIXED", "2026-12-29 2 SUCCEEDED 0 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E1 상세를 받다가 멈춰도 그때까지 고친 것은 남기고 그 수를 기록한다")
    void keepsFixedBeforeFailure() {
        when(stationPort.listVersions(null)).thenReturn(page(versions(501)));
        when(stationPort.getSnapshots(anyList()))
                .thenAnswer(call -> snapshots(call.getArgument(0)))
                .thenThrow(NO_RESPONSE)
                .thenAnswer(call -> snapshots(call.getArgument(0)));

        reconcileCopies.execute();
        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        assertThat(rows.count("station_copy")).isEqualTo(501);
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 500 FIXED", "2026-12-29 2 SUCCEEDED 1 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E1 station이 같은 커서를 되풀이하면 끝없이 묻지 않고 실패로 남긴다")
    void stopsRepeatedCursor() {
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(), "A", 0));
        when(stationPort.listVersions("A")).thenReturn(new VersionPage(Map.of(), "A", 0));

        reconcileCopies.execute();

        verify(stationPort, times(1)).listVersions("A");
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 0 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 E2 계약과 다르거나 응답에 없는 대여소만 빼고 나머지를 반영하며, 1시간 뒤에 다시 한다")
    void skipsOnlyWrong() {
        when(stationPort.listVersions(null))
                .thenReturn(new VersionPage(Map.of("001-S1", 1L), null, 1))
                .thenReturn(page(Map.of("001-S1", 1L, "001-S2", 1L)))
                .thenReturn(page(Map.of("001-S1", 1L, "001-S2", 1L)));
        when(stationPort.getSnapshots(List.of("001-S1"))).thenReturn(List.of(station("001-S1", 1, "OPERATING")));
        when(stationPort.getSnapshots(List.of("001-S2")))
                .thenReturn(List.of())
                .thenReturn(List.of(station("001-S2", 1, "OPERATING")));

        for (int hour = 0; hour < 3; hour++) {
            reconcileCopies.execute();
            clock.advance(Duration.ofHours(1));
        }

        assertThat(rows.count("station_copy")).isEqualTo(2);
        assertThat(attempts())
                .containsExactly(
                        "2026-12-29 1 FAILED 1 FIXED", "2026-12-29 2 FAILED 0 SAME", "2026-12-29 3 SUCCEEDED 1 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E2 상세 응답이 목록에서 본 버전보다 낮으면 받은 값은 반영하되 실패로 남기고, 1시간 뒤에 다시 한다")
    void failsBelowListedVersion() {
        applyStationChange.execute(station(STATION, 3, "WAIT_INSTALL"));
        when(stationPort.listVersions(null)).thenReturn(page(Map.of(STATION, 7L)));
        when(stationPort.getSnapshots(List.of(STATION)))
                .thenReturn(List.of(station(STATION, 5, "OPERATING")))
                .thenReturn(List.of(station(STATION, 7, "PAUSED")));

        reconcileCopies.execute();
        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 5L);
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 1 FIXED");

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 7L);
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 1 FIXED", "2026-12-29 2 SUCCEEDED 1 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E2 요청하지 않은 대여소가 응답에 있으면 반영하지 않는다")
    void ignoresUnrequested() {
        applyStationChange.execute(station("001-S2", 2, "OPERATING"));
        when(stationPort.listVersions(null)).thenReturn(page(Map.of("001-S1", 1L, "001-S2", 2L)));
        when(stationPort.getSnapshots(List.of("001-S1")))
                .thenReturn(List.of(
                        station("001-S1", 1, "OPERATING"),
                        station("001-S2", 9, "CLOSED"),
                        station("001-S3", 1, "OPERATING")));

        reconcileCopies.execute();

        assertThat(rows.texts("SELECT station_id || ':' || station_version FROM station_copy ORDER BY 1"))
                .containsExactly("001-S1:1", "001-S2:2");
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 1 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 3단계 대조하는 사이 이벤트로 목록의 버전 이상이 되었으면, 상세 응답이 낮거나 빠져 있어도 맞춘 것으로 본다")
    void acceptsVersionFromEvent() {
        when(stationPort.listVersions(null))
                .thenReturn(page(Map.of(STATION, 7L)))
                .thenReturn(page(Map.of(STATION, 9L)));
        when(stationPort.getSnapshots(List.of(STATION)))
                .thenAnswer(call -> {
                    applyStationChange.execute(station(STATION, 8, "PAUSED"));
                    return List.of(station(STATION, 5, "OPERATING"));
                })
                .thenAnswer(call -> {
                    applyStationChange.execute(station(STATION, 9, "OPERATING"));
                    return List.of();
                });

        reconcileCopies.execute();
        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 8L);
        clock.advance(Duration.ofDays(1));
        reconcileCopies.execute();

        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 9L);
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 0 FIXED", "2026-12-30 1 SUCCEEDED 0 SAME");
    }

    @Test
    @DisplayName("F-PRD-07 E3 대조하던 pod가 꺼지면 1시간 뒤 그 시도를 실패로 닫고 다시 한다")
    void closesAbandoned() {
        // 예외 처리도 돌지 못하고 끝나는 것을 대신한다
        when(stationPort.listVersions(null))
                .thenThrow(new AssertionError("pod 종료"))
                .thenReturn(page(Map.of()));

        assertThatThrownBy(reconcileCopies::execute).hasMessage("pod 종료");
        clock.advance(Duration.ofMinutes(59));
        reconcileCopies.execute();
        assertThat(attempts()).containsExactly("2026-12-29 1 null 0 null");

        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();
        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 0 null", "2026-12-29 2 SUCCEEDED 0 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 E3 1시간을 넘겨 실패로 닫힌 시도가 뒤늦게 끝나도 기록을 바꾸지 않는다")
    void ignoresLateFinish() {
        when(stationPort.listVersions(null))
                .thenAnswer(call -> {
                    clock.advance(Duration.ofHours(1));
                    reconcileCopies.execute();
                    return page(Map.of());
                })
                .thenReturn(page(Map.of()));

        reconcileCopies.execute();

        assertThat(attempts()).containsExactly("2026-12-29 1 FAILED 0 null", "2026-12-29 2 SUCCEEDED 0 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 날짜가 바뀌는 때에 전날 대조가 아직 돌고 있으면 새 날짜의 대조를 시작하지 않고, 끝난 뒤에 한다(D-PRD-12)")
    void waitsForRunningAcrossDates() {
        // 001은 02:01에 날짜가 바뀐다. 02:00에 시작한 전날 대조가 도는 동안 02:01에 다른 pod가 확인한다
        clock.moveTo(START.withHour(2).toZonedDateTime());
        when(stationPort.listVersions(null))
                .thenAnswer(call -> {
                    clock.advance(Duration.ofMinutes(1));
                    reconcileCopies.execute();
                    assertThat(rows.count("copy_sync_run")).isOne();
                    return page(Map.of());
                })
                .thenReturn(page(Map.of()));

        reconcileCopies.execute();
        verify(stationPort, times(1)).listVersions(null);

        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();
        assertThat(rows.texts("SELECT concat_ws(' ', sync_date, attempt_no, result) FROM copy_sync_run ORDER BY 1"))
                .containsExactly("2026-12-28 1 SUCCEEDED", "2026-12-29 1 SUCCEEDED");
    }

    @Test
    @DisplayName("F-PRD-07 4단계 tenant가 응답하지 않으면 지금 사본을 그대로 쓰고 다음 날 맞춘다")
    void keepsTenantCopy() {
        applyTenantStatus.execute(tenant(3, "ACTIVE"));
        when(tenantPort.getStatus()).thenThrow(NO_RESPONSE);

        reconcileCopies.execute();
        clock.advance(Duration.ofHours(2));
        reconcileCopies.execute();
        verify(tenantPort, times(1)).getStatus();
        assertThat(rows.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ACTIVE");

        doReturn(tenant(5, "ENDED")).when(tenantPort).getStatus();
        clock.advance(Duration.ofHours(22));
        reconcileCopies.execute();
        assertThat(rows.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ENDED");
        assertThat(attempts())
                .containsExactly("2026-12-29 1 SUCCEEDED 0 NO_RESPONSE", "2026-12-30 1 SUCCEEDED 0 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 E4 지자체 사본이 없는데 tenant가 응답하지 않으면 대여소를 맞췄어도 1시간 뒤 다시 한다")
    void retriesWithoutTenantCopy() {
        when(tenantPort.getStatus()).thenThrow(NO_RESPONSE);

        reconcileCopies.execute();
        doReturn(tenant(3, "ACTIVE")).when(tenantPort).getStatus();
        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        assertThat(attempts())
                .containsExactly("2026-12-29 1 SUCCEEDED 0 NO_RESPONSE", "2026-12-29 2 SUCCEEDED 0 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 5단계 대조에 실패한 날에도 보존 기간이 지난 기록을 지운다")
    void deletesAfterFailure() {
        when(stationPort.listVersions(null)).thenThrow(NO_RESPONSE);
        rows.run("""
                INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at)
                VALUES ('001-R1', 'RENT', '001-S1', '2026-09-01T00:00:00+09:00')
                """);

        reconcileCopies.execute();

        assertThat(rows.count("usage_event")).isZero();
    }

    @RepeatedTest(10)
    @DisplayName("F-PRD-07 두 pod가 함께 돌아도 한 쪽만 station과 tenant에 묻는다(D-PRD-12)")
    void runsOnceTogether() {
        when(stationPort.listVersions(null)).thenReturn(page(versions(5)));
        when(stationPort.getSnapshots(anyList())).thenAnswer(call -> snapshots(call.getArgument(0)));

        var outcomes = ConcurrentCalls.twice(() -> {
            reconcileCopies.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        verify(stationPort, times(1)).listVersions(null);
        verify(tenantPort, times(1)).getStatus();
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 5 FIXED");
    }

    @Test
    @DisplayName("F-PRD-07 3단계 대조하는 사이 이벤트로 더 새로운 값을 받았으면 늦게 온 응답이 되돌리지 않는다")
    void keepsNewerEvent() {
        when(stationPort.listVersions(null)).thenReturn(page(Map.of(STATION, 3L)));
        when(stationPort.getSnapshots(List.of(STATION))).thenAnswer(call -> {
            applyStationChange.execute(station(STATION, 4, "PAUSED"));
            return List.of(station(STATION, 3, "OPERATING"));
        });

        reconcileCopies.execute();

        assertThat(rows.row("SELECT * FROM station_copy"))
                .containsEntry("station_version", 4L)
                .containsEntry("status", "PAUSED");
        assertThat(attempts()).containsExactly("2026-12-29 1 SUCCEEDED 0 FIXED");
    }

    private static VersionPage page(Map<String, Long> versions) {
        return new VersionPage(versions, null, 0);
    }

    private static Map<String, Long> versions(int count) {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, count).forEach(no -> versions.put("001-S" + no, 1L));
        return versions;
    }

    private static List<StationSnapshot> snapshots(List<String> stationIds) {
        return stationIds.stream()
                .map(stationId -> station(stationId, 1, "OPERATING"))
                .toList();
    }

    /** 날짜, 시도, 결과, 고친 대여소 수, 지자체 결과 */
    private List<String> attempts() {
        assertThat(rows.count("copy_sync_run WHERE started_at < '" + START + "'"))
                .isZero();
        return rows.texts("""
                SELECT concat_ws(' ', sync_date, attempt_no, COALESCE(result, 'null'), fixed_station_count,
                                 COALESCE(tenant_result, 'null'))
                FROM copy_sync_run ORDER BY sync_date, attempt_no
                """);
    }
}
