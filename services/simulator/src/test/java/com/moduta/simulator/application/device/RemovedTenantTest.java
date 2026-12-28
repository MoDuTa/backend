package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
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
    AppFixture app;

    @Test
    @DisplayName("F-SIM-11 5단계 배포 설정에서 뺀 지자체는 부르지 않고 대조 기록을 그대로 두며, 남은 지자체는 계속 대조한다")
    void skipsRemovedTenant() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        fixture.changeStation("001-S1", 1, 5, "OPERATING");
        fixture.changeStation("002-S1", 1, 5, "OPERATING");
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

    private List<Map<String, Object>> removedSyncs() {
        return fixture.jdbc()
                .sql("SELECT * FROM copy_sync WHERE tenant_id = '002' ORDER BY source")
                .query()
                .listOfRows();
    }
}
