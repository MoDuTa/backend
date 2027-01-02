package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.TestKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 002를 철거해 배포 설정에서 뺀 상태. 002의 사본과 대조 기록은 중앙 DB에 남아 있다. */
@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
@TestPropertySource(properties = "moduta.tenants=001")
class RemovedTenantTest {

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

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SendDueStatusReports sendDueStatusReports;

    @Autowired
    ResendEvents resendEvents;

    @Autowired
    LockArrivedBikes lockArrivedBikes;

    @Autowired
    SendEvents sendEvents;

    @Autowired
    SendEventsBeforeUnlink sendEventsBeforeUnlink;

    @Autowired
    SendStatusReport sendStatusReport;

    @Autowired
    AppFixture app;

    @Test
    @DisplayName("F-SIM-11 5단계 배포 설정에서 뺀 지자체는 부르지 않고 대조 기록을 그대로 두며, 남은 지자체는 계속 대조한다")
    void skipsRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        // 설정에서 빼기 전에 만든 002의 기록
        fixture.jdbc()
                .sql(
                        "INSERT INTO copy_sync (tenant_id, source, next_sync_at) VALUES ('002', 'BIKE', :next), ('002', 'STATION', :next)")
                .param("next", DeviceTestConfig.START)
                .update();
        reconcileCopies.execute();
        when(bikePort.listVersions(anyString(), any())).thenReturn(new VersionPage(Map.of(), null));
        when(stationPort.listVersions(anyString(), any())).thenReturn(new VersionPage(Map.of(), null));
        List<Map<String, Object>> removed = removedSyncs();

        clock.moveTo(DeviceTestConfig.START.plusDays(1).toZonedDateTime());
        assertThat(reconcileCopies.execute()).isEqualTo(2);
        clock.moveTo(DeviceTestConfig.START.plusDays(2).toZonedDateTime());
        assertThat(reconcileCopies.execute()).isEqualTo(2);

        verify(bikePort, times(2)).listVersions("001", null);
        verify(stationPort, times(2)).listVersions("001", null);
        verify(bikePort, never()).listVersions(eq("002"), any());
        verify(stationPort, never()).listVersions(eq("002"), any());
        assertThat(removed).hasSize(2);
        assertThat(removedSyncs()).isEqualTo(removed);
    }

    @Test
    @DisplayName("F-SIM-10 2단계 S1 E2 배포 설정에서 뺀 지자체의 단말은 상태 보고도 사건 재전송도 하지 않고, 남은 지자체는 계속 보낸다")
    void doesNotSendForRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        String removed = fixture.linked("002-000001");
        String remaining = fixture.linked("001-000001");
        app.fillPending(removed, AppFixture.RENTAL, 1);
        app.fillPending(remaining, AppFixture.RENTAL, 1);
        when(rental.sendEvents(anyString(), any(), any(), any())).thenReturn(1L);
        clock.moveTo(DeviceTestConfig.START.plusMinutes(30).toZonedDateTime());

        assertThat(resendEvents.execute()).isOne();
        assertThat(sendDueStatusReports.execute()).isOne();

        verify(rental).sendEvents(eq("001-000001"), any(), any(), any());
        verify(rental).sendStatusReport(eq("001-000001"), any(), any(), any());
        verify(rental, never()).sendEvents(eq("002-000001"), any(), any(), any());
        verify(rental, never()).sendStatusReport(eq("002-000001"), any(), any(), any());
        assertThat(app.pendingEvents()).as("다시 넣으면 이어서 보낸다").hasSize(1);
    }

    @Test
    @DisplayName("F-SIM-10 1단계 S1 배포 설정에서 뺀 지자체의 예약한 잠금은 하되 그 사건을 바로 보내지 않고 남겨 둔다")
    void keepsReservedLockOfRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        String removed = fixture.linked("002-000001");
        fixture.open(removed);
        fixture.startMoving(removed);
        clock.moveTo(DeviceTestConfig.START.plusMinutes(10).toZonedDateTime());

        lockArrivedBikes.execute();
        // 커밋한 뒤 바로 보내는 일(SendEventsScheduler)을 대신한다
        assertThat(sendEvents.execute(removed)).isNull();

        verifyNoInteractions(rental);
        assertThat(fixture.device(removed)).containsEntry("lock_state", "LOCKED");
        assertThat(app.pendingSeqs()).containsExactly(1L);
    }

    @Test
    @DisplayName("F-SIM-11 E3 남은 지자체의 자산 변경으로 식별번호를 떼도, 배포 설정에서 뺀 지자체의 사건은 보내지 않고 남겨 둔다")
    void doesNotSendBeforeUnlinkingFromRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        TestKeys keys = TestKeys.create();
        fixture.load(keys);
        fixture.changeBike("002-000001", 1, keys);
        app.fillPending(fixture.deviceOf(keys), AppFixture.RENTAL, 1);

        sendEventsBeforeUnlink.execute(DeviceFixture.bike("001-000001", 1, keys));

        verifyNoInteractions(rental);
        assertThat(app.pendingSeqs()).containsExactly(1L);
    }

    @Test
    @DisplayName("F-SIM-10 2단계 집은 뒤 배포 설정에서 뺀 지자체의 자전거에 이어진 단말은 상태 보고를 보내지 않는다")
    void doesNotReportAfterMovingToRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        String removed = fixture.linked("002-000001");

        assertThat(sendStatusReport.execute(new DueReport(removed, "001-000001")))
                .isNull();

        verifyNoInteractions(rental);
        assertThat(fixture.device(removed)).containsEntry("last_report_at", null);
    }

    private List<Map<String, Object>> removedSyncs() {
        return fixture.jdbc()
                .sql("SELECT * FROM copy_sync WHERE tenant_id = '002' ORDER BY source")
                .query()
                .listOfRows();
    }
}
