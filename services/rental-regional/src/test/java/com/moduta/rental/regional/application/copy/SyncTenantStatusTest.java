package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.copy.dto.SyncTenantStatusCommand;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class SyncTenantStatusTest {

    private static final long END_NO = 42;

    @Autowired
    SyncTenantStatus syncTenantStatus;

    @Autowired
    ReconcileCopies reconcileCopies;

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

    @BeforeEach
    void emptySources() {
        when(bikePort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null, 0));
        when(stationPort.listVersions(null)).thenReturn(new VersionPage(Map.of(), null, 0));
        when(policyPort.getLastChangeNo()).thenReturn(0L);
        when(tenantPort.getStatus(null)).thenReturn(tenant(3, "ACTIVE"));
    }

    @Test
    @DisplayName("F-RNT-26 4단계 정리 확인에 답한 뒤의 대조가 성공하면 사본을 맞추고 그날의 대조는 다시 하지 않는다")
    void syncsAtOnce() {
        reconcileCopies.execute();
        doReturn(tenant(END_NO, "ENDED")).when(tenantPort).getStatus(null);

        sync();
        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        assertThat(fixture.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ENDED");
        verify(tenantPort, times(2)).getStatus(null);
    }

    @Test
    @DisplayName("F-RNT-26 E2 그날의 대조를 끝낸 뒤 정리 확인의 대조가 실패해도 1시간 뒤에 다시 한다")
    void retriesAfterAnHour() {
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(2));
        tenantStops();

        sync();
        clock.advance(Duration.ofMinutes(59));
        reconcileCopies.execute();
        verify(tenantPort, times(2)).getStatus(null);

        doReturn(tenant(END_NO, "ENDED")).when(tenantPort).getStatus(null);
        clock.advance(Duration.ofMinutes(1));
        reconcileCopies.execute();

        verify(tenantPort, times(3)).getStatus(null);
        assertThat(fixture.row("SELECT * FROM tenant_snapshot")).containsEntry("current_status", "ENDED");
        assertThat(log()).containsEntry("changed_count", 1).doesNotContainEntry("finished_at", null);
        // 앞서 성공한 기록은 그대로 남는다
        assertThat(fixture.count("copy_reconcile_log WHERE target_type = 'TENANT' AND finished_at IS NOT NULL"))
                .isEqualTo(2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-26 E4 정리 확인의 대조가 실패한 뒤 3시간 동안 끝내지 못하면 운영 경보를 요청한다")
    void alertsWhenKeepsFailing() {
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(2));
        tenantStops();

        sync();
        for (int hour = 1; hour <= 2; hour++) {
            clock.advance(Duration.ofHours(1));
            reconcileCopies.execute();
        }
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();

        List<OutboxEvents.Saved> alerts = OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01");
        assertThat(alerts).hasSize(1);
        assertThat(alerts.getFirst().payload().get("causeId").asString())
                .isEqualTo("RNT_COPY_SYNC_FAILED:001:2026-12-24T11:00:00+09:00");
        assertThat(alerts.getFirst().payload().get("params").get("target").asString())
                .isEqualTo("TENANT");
    }

    @Test
    @DisplayName("F-RNT-26 E4 이미 끝내지 못한 대조가 있으면 정리 확인의 대조가 실패해도 처음 실패한 시각을 바꾸지 않는다")
    void keepsFirstFailure() {
        tenantStops();
        reconcileCopies.execute();
        Map<String, Object> before = log();

        clock.advance(Duration.ofMinutes(30));
        sync();

        assertThat(log())
                .containsEntry("created_at", before.get("created_at"))
                .containsEntry("started_at", before.get("started_at"))
                .containsEntry("slot_no", before.get("slot_no"))
                .containsEntry("finished_at", null);
    }

    @Test
    @DisplayName("F-RNT-26 E4 끝내지 못한 대조가 있어도 정리 확인의 대조가 성공하면 닫고 경보하지 않는다")
    void closesOpenReconcile() {
        tenantStops();
        reconcileCopies.execute();
        clock.advance(Duration.ofMinutes(30));
        doReturn(tenant(END_NO, "ENDED")).when(tenantPort).getStatus(null);

        sync();
        tenantStops();
        clock.advance(Duration.ofHours(3));
        reconcileCopies.execute();

        assertThat(log()).containsEntry("changed_count", 1).doesNotContainEntry("finished_at", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01")).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-26 E4 전날의 장애가 끝난 뒤 정리 확인의 대조가 실패하면 새 장애로 보고 그때부터 3시간을 센다")
    void separatesFromEarlierFailure() {
        tenantStops();
        failHourly(3);
        assertThat(alertCauses()).containsExactly("RNT_COPY_SYNC_FAILED:001:2026-12-24T09:00:00+09:00");
        // 다음 날 새벽의 대조는 성공한다
        doReturn(tenant(3, "ACTIVE")).when(tenantPort).getStatus(null);
        clock.advance(Duration.ofHours(15));
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(8));

        tenantStops();
        sync();
        clock.advance(Duration.ofHours(1));
        failHourly(1);
        assertThat(alertCauses()).hasSize(1);

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(alertCauses())
                .containsExactly(
                        "RNT_COPY_SYNC_FAILED:001:2026-12-24T09:00:00+09:00",
                        "RNT_COPY_SYNC_FAILED:001:2026-12-25T11:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-26 E4 정리 확인의 대조가 같은 날 실패, 성공, 다시 실패하면 마지막 실패부터 3시간을 센다")
    void separatesFailuresInOneDay() {
        reconcileCopies.execute();
        clock.advance(Duration.ofHours(1));
        tenantStops();
        sync();
        clock.advance(Duration.ofHours(1));
        doReturn(tenant(3, "ACTIVE")).when(tenantPort).getStatus(null);
        reconcileCopies.execute();

        clock.advance(Duration.ofHours(1));
        tenantStops();
        sync();
        clock.advance(Duration.ofHours(1));
        failHourly(1);
        assertThat(alertCauses()).isEmpty();

        clock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        assertThat(alertCauses()).containsExactly("RNT_COPY_SYNC_FAILED:001:2026-12-24T12:00:00+09:00");
    }

    /** 지금 한 번 대조하고, 한 시간마다 {@code hours}번 더 한다. */
    private void failHourly(int hours) {
        reconcileCopies.execute();
        for (int hour = 0; hour < hours; hour++) {
            clock.advance(Duration.ofHours(1));
            reconcileCopies.execute();
        }
    }

    private List<String> alertCauses() {
        return OutboxEvents.ofType(fixture.jdbc(), "EV-COM-01").stream()
                .map(alert -> alert.payload().get("causeId").asString())
                .toList();
    }

    private void sync() {
        syncTenantStatus.execute(new SyncTenantStatusCommand(END_NO));
    }

    private void tenantStops() {
        doThrow(new IllegalStateException("응답 없음")).when(tenantPort).getStatus(null);
    }

    private Map<String, Object> log() {
        return fixture.row(
                "SELECT * FROM copy_reconcile_log WHERE target_type = 'TENANT' ORDER BY reconcile_date DESC, slot_no DESC LIMIT 1");
    }

    private static TenantStatusUpdate tenant(long appliedNo, String status) {
        return TenantStatusUpdate.fromSource(
                appliedNo, TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")), null, null);
    }
}
