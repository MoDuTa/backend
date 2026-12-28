package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.RespondToPermitTokenResult;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestKeys;
import com.moduta.simulator.domain.device.TestRental;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 002에서 쓰던 단말이 사건 두 건을 보내지 못한 채 001의 자전거에 이어진 상태 */
@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class MovedToOtherTenantTest {

    private static final String OLD_BIKE = "002-000001";
    private static final String OLD_RENTAL = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632009";

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SendEvents sendEvents;

    @Autowired
    SendStatusReport sendStatusReport;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private final TestKeys keys = TestKeys.create();
    private String deviceId;

    @BeforeEach
    void moveToOtherTenant() {
        clock.moveTo(START.toZonedDateTime());
        app.registerServerKeys();
        app.devices().load(keys);
        deviceId = app.devices().deviceOf(keys);
        app.devices().changeBike(OLD_BIKE, 1, keys);
        app.fillPending(deviceId, OLD_RENTAL, 2);
        app.devices().changeBike(OLD_BIKE, 2, null);
        app.devices().changeBike(BIKE, 1, keys);
    }

    @Test
    @DisplayName("S1 2단계 D-SIM-43 앞 지자체의 사건만 남았으면 보내지 않고, 다시 보낼 시각도 정하지 않는다")
    void keepsEventsOfOldTenant() {
        assertThat(sendEvents.execute(deviceId)).isNull();

        verifyNoInteractions(rental);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().device(deviceId)).containsEntry("next_event_send_at", null);
    }

    @Test
    @DisplayName("S1 2단계 D-SIM-43 새 지자체에서 생긴 사건만 보내고, 큰 확인 순번을 받아도 앞 지자체의 사건은 지우지 않는다")
    void sendsOnlyEventsOfNewTenant() {
        app.rent(RENTAL);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(4L);

        assertThat(sendEvents.execute(deviceId)).isNull();

        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental).sendEvents(eq(BIKE), any(), any(), events.capture());
        assertThat(rentalIds(events.getValue())).containsExactly(RENTAL, RENTAL);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().device(deviceId)).containsEntry("next_event_send_at", null);
    }

    @Test
    @DisplayName("F-SIM-10 2단계 D-SIM-43 상태 보고에도 앞 지자체의 사건을 싣지 않는다")
    void reportsWithoutEventsOfOldTenant() {
        when(rental.sendStatusReport(any(), any(), any(), any())).thenReturn(0L);

        assertThat(sendStatusReport.execute(new DueReport(deviceId, BIKE))).isNull();

        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental).sendStatusReport(eq(BIKE), any(), any(), events.capture());
        assertThat(events.getValue()).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-07 5단계 D-SIM-43 앱에 맡기는 봉인된 사건 기록에도 앞 지자체의 사건을 넣지 않는다")
    void sealsWithoutEventsOfOldTenant() {
        RespondToPermitTokenResult result = app.sendToken("RENT", RENTAL, 1);

        assertThat(result.getSealedRecords()).isNull();
    }

    @Test
    @DisplayName("S1 3단계 D-SIM-43 앞 지자체의 자전거로 돌아오면 남겨 둔 사건을 이어서 보내고, 그사이 받은 것보다 작은 확인 순번으로도 지운다")
    void resumesWhenMovedBack() {
        app.rent(RENTAL);
        when(rental.sendEvents(eq(BIKE), any(), any(), any())).thenReturn(4L);
        sendEvents.execute(deviceId);
        when(rental.sendEvents(eq(OLD_BIKE), any(), any(), any())).thenReturn(2L);

        app.devices().changeBike(BIKE, 2, null);
        app.devices().changeBike(OLD_BIKE, 3, keys);
        assertThat(app.devices().device(deviceId).get("next_event_send_at")).isNotNull();
        assertThat(sendEvents.execute(deviceId)).isNull();

        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental).sendEvents(eq(OLD_BIKE), any(), any(), events.capture());
        assertThat(rentalIds(events.getValue())).containsExactly(OLD_RENTAL, OLD_RENTAL);
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId))
                .containsEntry("acked_seq", 4L)
                .containsEntry("next_event_send_at", null);
    }

    private static List<String> rentalIds(List<SignedValue> events) {
        return events.stream()
                .map(event -> TestRental.json(event).get("rentalId").asString())
                .toList();
    }
}
