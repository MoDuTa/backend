package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.policy;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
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
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null));
        when(policyPort.getLastChangeNo()).thenReturn(0L);
        when(tenantPort.getStatus(null)).thenReturn(tenant(3, "ACTIVE"));
    }

    @Test
    @DisplayName("F-RNT-26 4단계 사본에 없거나 버전이 낮은 것만 상세를 받아 반영하고, 놓친 등록은 이용 정보까지 만든다")
    void fillsMissing() {
        applyBikeChange.execute(bike(BIKE, 2, "ACTIVE"));
        applyBikeChange.execute(bike("001-000002", 5, "ACTIVE"));
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(Map.of(BIKE, 3L, "001-000002", 5L), "001-000002"));
        when(bikePort.listVersions("001-000002")).thenReturn(new VersionPage(Map.of("001-000003", 1L), null));
        when(bikePort.getSnapshots(List.of(BIKE, "001-000003")))
                .thenReturn(List.of(bike(BIKE, 3, "INSPECTION"), bike("001-000003", 1, "ACTIVE")));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(STATION, 7L), null));
        when(stationPort.getSnapshots(List.of(STATION)))
                .thenReturn(List.of(station(STATION, 7, "OPERATING", "001-B1")));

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
    @DisplayName("API-BIK-17 상세는 200건씩 나눠 묻는다")
    void splitsSnapshots() {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, 201).forEach(no -> versions.put("001-%06d".formatted(no), 1L));
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(versions, null));
        when(bikePort.getSnapshots(anyList())).thenAnswer(call -> snapshotsOf(call.getArgument(0)));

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

        doReturn(new VersionPage(Map.of(BIKE, 2L), null)).when(bikePort).listVersions(null);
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
    @DisplayName("F-RNT-26 4단계 바뀐 건수가 대상의 1%를 넘을 때만 운영 경보를 요청한다")
    void alertsWhenLarge() {
        reconcileHundredBikes(1);
        assertThat(events("EV-COM-01")).isEmpty();

        clock.advance(Duration.ofDays(1));
        reconcileHundredBikes(2);

        assertThat(events("EV-COM-01")).hasSize(1);
        OutboxEvents.Saved alert = events("EV-COM-01").getFirst();
        assertThat(alert.topic()).isEqualTo("001.rental.ops-alert-requested");
        assertThat(alert.payload().get("alertType").asString()).isEqualTo("RNT_COPY_DIFF_LARGE");
        assertThat(alert.payload().get("target").asString()).isEqualTo("ROOT");
        assertThat(alert.payload().get("priority").asString()).isEqualTo("URGENT");
        assertThat(alert.payload().get("occurredAt").asString()).isEqualTo("2026-12-25T09:00:00+09:00");
        assertThat(alert.payload().get("validUntil").asString()).isEqualTo("2026-12-26T09:00:00+09:00");
        assertThat(alert.payload().get("businessId").asString()).isEqualTo("001");
        assertThat(alert.payload().get("params").get("target").asString()).isEqualTo("BIKE");
        assertThat(alert.payload().get("params").get("changedCount").asInt()).isEqualTo(2);
        assertThat(alert.payload().get("params").get("totalCount").asInt()).isEqualTo(100);
    }

    @Test
    @DisplayName("F-RNT-26 E2 많이 바꾼 뒤 도중에 실패해도 그때까지 바꾼 수로 경보하고, 다시 할 때 남은 것만 채운다")
    void alertsWhenStopped() {
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, 201).forEach(no -> versions.put("001-%06d".formatted(no), 1L));
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(versions, null));
        when(bikePort.getSnapshots(anyList()))
                .thenAnswer(call -> snapshotsOf(call.getArgument(0)))
                .thenThrow(new IllegalStateException("응답 없음"))
                .thenAnswer(call -> snapshotsOf(call.getArgument(0)));

        reconcileCopies.execute();

        assertThat(fixture.count("bike_copy")).isEqualTo(200);
        assertThat(log("BIKE")).containsEntry("finished_at", null);
        assertThat(events("EV-COM-01")).hasSize(1);
        assertThat(events("EV-COM-01")
                        .getFirst()
                        .payload()
                        .get("params")
                        .get("changedCount")
                        .asInt())
                .isEqualTo(200);

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        assertThat(fixture.count("bike_copy")).isEqualTo(201);
        assertThat(log("BIKE")).containsEntry("changed_count", 1);
        assertThat(events("EV-COM-01")).hasSize(1);
    }

    @RepeatedTest(5)
    @DisplayName("D-RNT-140 두 pod가 함께 돌아도 대조는 한 번이고 결과가 같다")
    void runsOnceTogether() {
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(Map.of(BIKE, 3L), null));
        when(bikePort.getSnapshots(any())).thenReturn(List.of(bike(BIKE, 3, "ACTIVE")));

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

    private static List<BikeSnapshot> snapshotsOf(List<String> bikeNos) {
        return bikeNos.stream().map(bikeNo -> bike(bikeNo, 1, "ACTIVE")).toList();
    }

    /** 자전거 100대 가운데 {@code changed}대만 사본보다 새 버전인 날의 대조 */
    private void reconcileHundredBikes(int changed) {
        fixture.jdbc().sql("""
                INSERT INTO bike_copy (bike_no, bike_version, operation_status, current_public_key)
                SELECT '001-' || lpad(n::text, 6, '0'), 1, 'ACTIVE', decode(repeat('00', 32), 'hex')
                FROM generate_series(1, 100) n
                ON CONFLICT (bike_no) DO UPDATE SET bike_version = 1
                """).update();
        Map<String, Long> versions = new LinkedHashMap<>();
        IntStream.rangeClosed(1, 100).forEach(no -> versions.put("001-%06d".formatted(no), no <= changed ? 2L : 1L));
        doReturn(new VersionPage(versions, null)).when(bikePort).listVersions(null);
        List<BikeSnapshot> snapshots = IntStream.rangeClosed(1, changed)
                .mapToObj(no -> bike("001-%06d".formatted(no), 2, "ACTIVE"))
                .toList();
        doReturn(snapshots).when(bikePort).getSnapshots(anyList());
        reconcileCopies.execute();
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
