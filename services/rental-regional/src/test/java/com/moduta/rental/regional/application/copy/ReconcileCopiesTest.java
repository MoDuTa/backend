package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.policy;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.domain.copy.PolicyChange;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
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
import tools.jackson.databind.JsonNode;

@CopyTest
class ReconcileCopiesTest {

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    BikePort bikePort;

    @Autowired
    StationPort stationPort;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    /** 원본과 사본이 모두 비어 있고 지자체는 활성이다. */
    @BeforeEach
    void emptySources() {
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null, 0));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null, 0));
        when(policyPort.getLastChangeNo()).thenReturn(0L);
        when(tenantPort.getStatus(null)).thenReturn(tenant(3, "ACTIVE"));
    }

    @Test
    @DisplayName("F-RNT-26 4단계 사본에 없거나 버전이 낮은 것만 상세를 받아 반영하고, 놓친 등록은 이용 정보까지 만든다")
    void fillsMissing() {
        applyBikeChange.execute(bike(BIKE, 2, "ACTIVE"));
        applyBikeChange.execute(bike("001-000002", 5, "ACTIVE"));
        when(bikePort.listVersions(null))
                .thenReturn(new VersionPage(Map.of(BIKE, 3L, "001-000002", 5L), "001-000002", 0));
        when(bikePort.listVersions("001-000002")).thenReturn(new VersionPage(Map.of("001-000003", 1L), null, 0));
        when(bikePort.getSnapshots(List.of(BIKE, "001-000003")))
                .thenReturn(
                        new SnapshotBatch<>(List.of(bike(BIKE, 3, "INSPECTION"), bike("001-000003", 1, "ACTIVE")), 0));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(STATION, 7L), null, 0));
        when(stationPort.getSnapshots(List.of(STATION)))
                .thenReturn(new SnapshotBatch<>(List.of(station(STATION, 7, "OPERATING", "001-B1")), 0));

        reconcileCopies.execute();

        verify(bikePort, times(1)).getSnapshots(anyList());
        assertThat(fixture.texts("SELECT bike_no || ':' || bike_version FROM bike_copy ORDER BY bike_no"))
                .containsExactly("001-000001:3", "001-000002:5", "001-000003:1");
        assertThat(fixture.count("bike_usage")).isEqualTo(3);
        assertThat(fixture.count("station_beacon_copy")).isOne();
        assertThat(log("BIKE")).containsEntry("changed_count", 2);
        assertThat(log("STATION")).containsEntry("changed_count", 1);
        assertThat(log("POLICY")).containsEntry("changed_count", 0).containsEntry("slot_no", 8);
        assertThat(log("TENANT")).containsEntry("changed_count", 1);
        assertThat(fixture.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ACTIVE");
    }

    @Test
    @DisplayName("F-RNT-26 E3 값이 계약과 다른 것만 빼고 뒤의 묶음까지 반영하며, 끝내지 않고 1시간 뒤에 다시 한다")
    void skipsOnlyRejected() {
        addBikes(1_000);
        doReturn(new VersionPage(versions(1_000, 201), null, 0)).when(bikePort).listVersions(null);
        when(bikePort.getSnapshots(anyList()))
                .thenAnswer(call -> {
                    List<String> bikeNos = call.getArgument(0);
                    return new SnapshotBatch<>(
                            snapshotsOf(bikeNos.subList(1, bikeNos.size()), 2).snapshots(), 1);
                })
                .thenAnswer(call -> snapshotsOf(call.getArgument(0), 2));

        reconcileCopies.execute();
        assertThat(fixture.texts("SELECT bike_no FROM bike_copy WHERE bike_version = 1 AND bike_no <= '001-000201'"))
                .containsExactly("001-000001");
        assertThat(log("BIKE")).containsEntry("finished_at", null);

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(fixture.count("bike_copy WHERE bike_version = 2")).isEqualTo(201);
        assertThat(log("BIKE")).containsEntry("changed_count", 1);
    }

    @Test
    @DisplayName("API-BIK-17 상세는 200건씩 나눠 묻는다")
    void splitsSnapshots() {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, 201).forEach(no -> versions.put("001-%06d".formatted(no), 1L));
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(versions, null, 0));
        when(bikePort.getSnapshots(anyList())).thenAnswer(call -> snapshotsOf(call.getArgument(0), 1));

        reconcileCopies.execute();

        verify(bikePort, times(2)).getSnapshots(anyList());
        assertThat(fixture.count("bike_copy")).isEqualTo(201);
    }

    @Test
    @DisplayName("F-RNT-26 3단계 같은 날의 대조는 한 번이고, 정책은 다음 시간에 다시 확인한다")
    void runsOncePerSlot() {
        reconcileCopies.execute();
        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();
        verify(bikePort, times(1)).listVersions(null);
        verify(policyPort, times(2)).getLastChangeNo();

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        verify(bikePort, times(1)).listVersions(null);
        verify(policyPort, times(3)).getLastChangeNo();

        clock.advance(Duration.ofDays(1));
        reconcileCopies.execute();
        verify(bikePort, times(2)).listVersions(null);
        verify(tenantPort, times(2)).getStatus(null);
    }

    @Test
    @DisplayName("F-RNT-26 E2 원본이 응답하지 않으면 사본을 그대로 두고 나머지를 계속하며, 1시간 뒤에 다시 한다")
    void retriesAfterAnHour() {
        applyBikeChange.execute(bike(BIKE, 2, "ACTIVE"));
        when(bikePort.listVersions(null)).thenThrow(new IllegalStateException("응답 없음"));

        reconcileCopies.execute();

        assertThat(fixture.row("SELECT * FROM bike_copy")).containsEntry("bike_version", 2L);
        assertThat(log("BIKE")).containsEntry("finished_at", null);
        assertThat(log("STATION").get("finished_at")).isNotNull();
        assertThat(log("TENANT").get("finished_at")).isNotNull();

        clock.advance(Duration.ofMinutes(59));
        reconcileCopies.execute();
        verify(bikePort, times(1)).listVersions(null);

        doReturn(new VersionPage(Map.of(BIKE, 2L), null, 0)).when(bikePort).listVersions(null);
        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();
        verify(bikePort, times(2)).listVersions(null);
        assertThat(log("BIKE").get("finished_at")).isNotNull();
    }

    @Test
    @DisplayName("F-RNT-26 4단계 정책의 마지막 순서가 사본보다 크면 전체로 바꾸고, 같으면 확인한 시각만 남긴다")
    void reconcilesPolicy() {
        applyPolicyChange.execute(PolicyChange.deliver(policy("P1", 1, "2026-12-01T00:00:00+09:00", 100)));
        when(policyPort.getLastChangeNo()).thenReturn(1L);
        reconcileCopies.execute();
        verify(policyPort, never()).getSnapshot();
        assertThat(fixture.row("SELECT * FROM policy_sync").get("checked_at")).isNotNull();

        clock.advance(Duration.ofHours(1));
        when(policyPort.getLastChangeNo()).thenReturn(2L);
        when(policyPort.getSnapshot())
                .thenReturn(new PolicySnapshot(2, policy("P1", 2, "2026-12-01T00:00:00+09:00", 150), List.of()));
        reconcileCopies.execute();

        assertThat(fixture.row("SELECT * FROM policy_copy")).containsEntry("unit_fee", 150);
        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 2L);
    }

    @Test
    @DisplayName("F-RNT-26 4단계 놓친 운영 중지도 이벤트처럼 반영해 알리고 회신한다")
    void appliesMissedStop() {
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");
        when(tenantPort.getStatus(null)).thenReturn(tenant(5, "PAUSED"));

        reconcileCopies.execute();

        assertThat(events("EV-RNT-07")).hasSize(1);
        assertThat(events("EV-RNT-13")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-26 3단계 원본과 다른 건수가 5건 이상이면서 대상의 1%를 넘을 때만 운영 경보를 요청한다")
    void alertsWhenLarge() {
        reconcileBikes(100, 4);
        clock.advance(Duration.ofDays(1));
        reconcileBikes(500, 5);
        assertThat(events("EV-COM-01")).isEmpty();

        clock.advance(Duration.ofDays(1));
        reconcileBikes(100, 5);

        assertThat(events("EV-COM-01")).hasSize(1);
        OutboxEvents.Saved alert = events("EV-COM-01").getFirst();
        assertThat(alert.topic()).isEqualTo("001.rental.ops-alert-requested");
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("RNT_COPY_DIFF_LARGE");
        assertThat(alert.payload().get("target").asString()).isEqualTo("ROOT");
        assertThat(alert.payload().get("priority").asString()).isEqualTo("URGENT");
        assertThat(alert.payload().get("occurredAt").asString()).isEqualTo("2026-12-26T09:00:00+09:00");
        assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-27T09:00:00+09:00");
        assertThat(alert.payload().get("businessId").asString()).isEqualTo("001");
        assertThat(alert.payload().get("params").get("target").asString()).isEqualTo("BIKE");
        assertThat(alert.payload().get("params").get("changedCount").asInt()).isEqualTo(5);
        assertThat(alert.payload().get("params").get("totalCount").asInt()).isEqualTo(100);
    }

    @Test
    @DisplayName("F-RNT-26 3단계 고치다가 실패해 두 번에 나눠 고쳐도, 원본과 달랐던 전체 건수로 한 번 경보한다")
    void alertsWhenStopped() {
        // 한 번에 고치는 200대는 2만 대의 1%라 넘지 않지만, 원본과 다른 것은 400대(2%)다
        addBikes(20_000);
        doReturn(new VersionPage(versions(20_000, 400), null, 0)).when(bikePort).listVersions(null);
        when(bikePort.getSnapshots(anyList()))
                .thenAnswer(call -> snapshotsOf(call.getArgument(0), 2))
                .thenThrow(new IllegalStateException("응답 없음"))
                .thenAnswer(call -> snapshotsOf(call.getArgument(0), 2));

        reconcileCopies.execute();
        assertThat(fixture.count("bike_copy WHERE bike_version = 2")).isEqualTo(200);
        assertThat(log("BIKE")).containsEntry("finished_at", null);

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(fixture.count("bike_copy WHERE bike_version = 2")).isEqualTo(400);
        assertThat(log("BIKE")).containsEntry("changed_count", 200);

        assertThat(events("EV-COM-01")).hasSize(1);
        JsonNode params = events("EV-COM-01").getFirst().payload().get("params");
        assertThat(params.get("changedCount").asInt()).isEqualTo(400);
        assertThat(params.get("totalCount").asInt()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("F-RNT-26 3단계 사본을 바꾼 뒤 pod가 죽어도 경보가 남는다")
    void alertsWhenKilled() {
        addBikes(100);
        doReturn(new VersionPage(versions(100, 5), null, 0)).when(bikePort).listVersions(null);
        // 예외 처리도 돌지 못하고 끝나는 것을 대신한다
        doAnswer(call -> {
                    applyBikeChange.execute(bike(BIKE, 2, "ACTIVE"));
                    throw new AssertionError("pod 종료");
                })
                .doAnswer(call -> snapshotsOf(call.getArgument(0), 2))
                .when(bikePort)
                .getSnapshots(anyList());

        assertThatThrownBy(reconcileCopies::execute).hasMessage("pod 종료");
        assertThat(fixture.count("bike_copy WHERE bike_version = 2")).isOne();
        assertThat(events("EV-COM-01")).hasSize(1);

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(log("BIKE")).containsEntry("changed_count", 4);
        assertThat(events("EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-26 3단계 처음 채우는 대조는 경보하지 않지만, 대조를 끝낸 뒤에 사본이 비면 경보한다")
    void skipsFirstFill() {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, 5).forEach(no -> versions.put("001-S" + no, 1L));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(versions, null, 0));
        when(stationPort.getSnapshots(anyList()))
                .thenReturn(new SnapshotBatch<>(
                        versions.keySet().stream()
                                .map(stationId -> station(stationId, 1, "OPERATING"))
                                .toList(),
                        0));
        reconcileCopies.execute();
        assertThat(fixture.count("station_copy")).isEqualTo(5);
        assertThat(events("EV-COM-01")).isEmpty();

        fixture.jdbc().sql("DELETE FROM station_copy").update();
        clock.advance(Duration.ofDays(1));
        reconcileCopies.execute();
        assertThat(events("EV-COM-01")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-26 E4 처음 실패한 뒤 3시간 동안 끝내지 못하면 운영 경보를 요청하고, 계속돼도 원인 번호가 같다")
    void alertsWhenKeepsFailing() {
        when(stationPort.listVersions(null)).thenThrow(new IllegalStateException("응답 없음"));
        failHourly(3);
        assertThat(events("EV-COM-01")).isEmpty();

        failHourly(1);
        assertThat(events("EV-COM-01")).hasSize(1);
        JsonNode alert = events("EV-COM-01").getFirst().payload();
        assertThat(alert.get("alertType").asString()).isEqualTo("RNT_COPY_SYNC_FAILED");
        assertThat(alert.get("causeId").asString()).isEqualTo("RNT_COPY_SYNC_FAILED:001:2026-12-24T09:00:00+09:00");
        assertThat(alert.get("params").get("target").asString()).isEqualTo("STATION");
        assertThat(alert.get("params").get("failedSince").asString()).isEqualTo("2026-12-24T09:00:00+09:00");

        // 날이 바뀌어 새 대조가 돼도 같은 실패다
        failHourly(24);
        assertThat(events("EV-COM-01"))
                .extracting(event -> event.payload().get("causeId").asString())
                .containsOnly("RNT_COPY_SYNC_FAILED:001:2026-12-24T09:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-26 E4 매시간 새로 하는 정책 대조도 이어서 센다. 한 번 끝내면 처음부터 다시 센다")
    void restartsCountAfterSuccess() {
        when(policyPort.getLastChangeNo()).thenThrow(new IllegalStateException("응답 없음"));
        failHourly(3);
        doReturn(0L).when(policyPort).getLastChangeNo();
        failHourly(1);

        when(policyPort.getLastChangeNo()).thenThrow(new IllegalStateException("응답 없음"));
        failHourly(3);
        assertThat(events("EV-COM-01")).isEmpty();

        failHourly(1);
        assertThat(events("EV-COM-01"))
                .extracting(event -> event.payload().get("causeId").asString())
                .containsExactly("RNT_COPY_SYNC_FAILED:001:2026-12-24T13:00:00+09:00");
    }

    @Test
    @DisplayName("EV-COM-01 같은 대조를 다시 해도 원인 번호가 같아 notification이 한 번만 알린다")
    void keepsCauseId() {
        addBikes(100);
        doReturn(new VersionPage(versions(100, 5), null, 0)).when(bikePort).listVersions(null);
        when(bikePort.getSnapshots(anyList())).thenThrow(new IllegalStateException("응답 없음"));

        reconcileCopies.execute();
        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        assertThat(events("EV-COM-01")).hasSize(2);
        assertThat(events("EV-COM-01"))
                .extracting(alert -> alert.payload().get("causeId").asString())
                .allMatch(causeId -> causeId.startsWith("RNT_COPY_DIFF_LARGE:001:") && causeId.endsWith("+09:00"))
                .containsOnly(
                        events("EV-COM-01").getFirst().payload().get("causeId").asString());
    }

    @RepeatedTest(5)
    @DisplayName("D-RNT-140 두 pod가 함께 돌아도 대조는 한 번이고 결과가 같다")
    void runsOnceTogether() {
        addBikes(100);
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(versions(100, 5), null, 0));
        when(bikePort.getSnapshots(any())).thenAnswer(call -> snapshotsOf(call.getArgument(0), 2));

        var outcomes = ConcurrentCalls.twice(() -> {
            reconcileCopies.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        verify(bikePort, times(1)).listVersions(null);
        assertThat(fixture.count("copy_reconcile_log WHERE finished_at IS NOT NULL"))
                .isEqualTo(4);
        assertThat(events("EV-RNT-13")).hasSize(1);
        assertThat(events("EV-COM-01")).hasSize(1);
    }

    private static SnapshotBatch<BikeSnapshot> snapshotsOf(List<String> bikeNos, long version) {
        return new SnapshotBatch<>(
                bikeNos.stream().map(bikeNo -> bike(bikeNo, version, "ACTIVE")).toList(), 0);
    }

    /** 한 시간마다 한 번씩 대조한다. */
    private void failHourly(int times) {
        IntStream.range(0, times).forEach(time -> {
            reconcileCopies.execute();
            clock.advance(Duration.ofHours(1));
        });
    }

    /** 자전거 {@code total}대 가운데 {@code changed}대만 사본보다 새 버전인 날의 대조 */
    private void reconcileBikes(int total, int changed) {
        addBikes(total);
        doReturn(new VersionPage(versions(total, changed), null, 0))
                .when(bikePort)
                .listVersions(null);
        doAnswer(call -> snapshotsOf(call.getArgument(0), 2)).when(bikePort).getSnapshots(anyList());
        reconcileCopies.execute();
    }

    /** 버전 1의 자전거 사본 */
    private void addBikes(int count) {
        fixture.jdbc().sql("""
                INSERT INTO bike_copy (bike_no, bike_version, operation_status, current_public_key)
                SELECT '001-' || lpad(n::text, 6, '0'), 1, 'ACTIVE', decode(repeat('00', 32), 'hex')
                FROM generate_series(1, ?) n
                ON CONFLICT (bike_no) DO UPDATE SET bike_version = 1
                """).param(count).update();
    }

    /** 앞의 {@code changed}대만 버전 2인 원본 */
    private static Map<String, Long> versions(int total, int changed) {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, total).forEach(no -> versions.put("001-%06d".formatted(no), no <= changed ? 2L : 1L));
        return versions;
    }

    private Map<String, Object> log(String target) {
        return fixture.row("SELECT * FROM copy_reconcile_log WHERE target_type = '%s'".formatted(target));
    }

    private List<OutboxEvents.Saved> events(String type) {
        return OutboxEvents.ofType(fixture.jdbc(), type);
    }

    private static TenantStatusUpdate tenant(long appliedNo, String status) {
        return TenantStatusUpdate.fromSource(
                appliedNo, TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")), null, null);
    }
}
