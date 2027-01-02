package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.application.port.VersionPage;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestKeys;
import com.moduta.simulator.domain.device.TestRental;
import com.moduta.simulator.infra.event.consume.BikeAssetChangedHandler;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class SendEventsBeforeUnlinkTest {

    @MockitoBean
    DeviceMessagePort rental;

    @MockitoBean
    BikePort bikePort;

    @MockitoBean
    StationPort stationPort;

    @Autowired
    BikeAssetChangedHandler handler;

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    GetReadiness getReadiness;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
        app.fillPending(deviceId, RENTAL, 1);
    }

    @Test
    @DisplayName("F-SIM-11 E3 단말을 바꾸면 이전 단말의 남은 사건을 트랜잭션 밖에서 먼저 보내고 식별번호를 뗀다")
    void sendsBeforeUnlink() {
        when(rental.sendEvents(any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(app.devices().device(deviceId)).containsEntry("bike_no", BIKE);
            return 1L;
        });

        change(2, TestKeys.create());

        verify(rental).sendEvents(eq(BIKE), any(), any(), any());
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId)).containsEntry("bike_no", null);
        assertThat(getReadiness.execute().getWaitingPendingEventCount()).isZero();
    }

    @Test
    @DisplayName("F-SIM-11 E3 D-SIM-19 보내지 못해도 식별번호를 떼고, 남은 사건은 콘솔의 준비 상태에 보인다")
    void unlinksEvenWhenNotSent() {
        when(rental.sendEvents(any(), any(), any(), any())).thenThrow(RemoteCallException.error("gateway", 503, null));

        change(2, null);

        verify(rental).sendEvents(eq(BIKE), any(), any(), any());
        assertThat(app.devices().device(deviceId)).containsEntry("bike_no", null);
        assertThat(app.pendingSeqs()).containsExactly(1L);
        assertThat(getReadiness.execute().getWaitingPendingEventCount()).isOne();
    }

    @Test
    @DisplayName("F-SIM-11 E3 D-SIM-41 도착해서 잠글 단말이면 예약한 잠금을 먼저 하고, 그 잠금 결과까지 보낸 뒤 식별번호를 뗀다")
    void locksArrivedBeforeUnlink() {
        app.devices().jdbc().sql("DELETE FROM pending_event").update();
        app.devices().open(deviceId);
        app.devices().startMoving(deviceId);
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);

        change(2, null);

        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental).sendEvents(eq(BIKE), any(), any(), events.capture());
        assertThat(events.getValue())
                .singleElement()
                .satisfies(event -> assertThat(
                                TestRental.json(event).get("eventType").asString())
                        .isEqualTo("LOCK_RESULT"));
        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", null)
                .containsEntry("lock_state", "LOCKED");
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-11 E3 D-SIM-41 예약한 잠금을 하지 못하면 식별번호를 떼지 않고, 이벤트가 다시 오면 잠금 결과까지 보낸 뒤 뗀다")
    void keepsReservedLockWhenLockFails() {
        app.devices().jdbc().sql("DELETE FROM pending_event").update();
        reserveLock();
        clock.moveTo(START.plusMinutes(10).toZonedDateTime());
        String encKeyId = breakSigning();
        EventEnvelope event = bikeChanged(BIKE, 2, null);

        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(ArrivedLockPendingException.class);

        assertReservedLockKept();
        verifyNoInteractions(rental);

        useEncKey(encKeyId);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);
        handler.handle(event);

        assertLockResultSentAndUnlinked(1);
    }

    @Test
    @DisplayName("F-SIM-11 E3 D-SIM-41 사건을 보내는 사이 도착하면 예약을 지우지 않고, 이벤트가 다시 오면 잠금 결과까지 보낸 뒤 뗀다")
    void keepsReservedLockWhenArrivedWhileSending() {
        reserveLock();
        when(rental.sendEvents(any(), any(), any(), any()))
                .thenAnswer(call -> {
                    clock.moveTo(START.plusMinutes(10).toZonedDateTime());
                    return 1L;
                })
                .thenReturn(2L);
        EventEnvelope event = bikeChanged(BIKE, 2, null);

        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(ArrivedLockPendingException.class);
        assertReservedLockKept();

        handler.handle(event);

        assertLockResultSentAndUnlinked(2);
    }

    @Test
    @DisplayName("F-SIM-11 E2 E3 단말이 그대로거나 이미 반영한 버전이거나 남은 사건이 없으면 보내지 않는다")
    void sendsOnlyWhenUnlinking() {
        TestKeys other = TestKeys.create();
        change(1, other);
        app.devices().jdbc().sql("DELETE FROM pending_event").update();
        change(2, other);

        verifyNoInteractions(rental);
    }

    @Test
    @DisplayName("F-SIM-11 E3 D-SIM-38 같은 공개키가 번호가 더 작은 자전거로 옮겨 가도 앞 자전거의 번호로 먼저 보낸다")
    void sendsBeforeMovingToSmallerBikeNo() {
        String key = Base64.getEncoder().encodeToString(app.publicKey(deviceId));
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(1L);

        change("001-000999", 1, key);
        verifyNoInteractions(rental);
        change("001-000100", 1, key);

        verify(rental).sendEvents(eq(BIKE), any(), any(), any());
        assertThat(app.devices().device(deviceId)).containsEntry("bike_no", "001-000100");
    }

    @Test
    @DisplayName("F-SIM-11 E3 5단계 사본 대조로 식별번호를 뗄 때도 남은 사건을 먼저 보낸다")
    void sendsWhenReconciling() {
        reconcileCopies.execute();
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(1L);
        when(bikePort.listVersions(any(), any())).thenReturn(new VersionPage(Map.of(), null));
        when(bikePort.listVersions(eq("001"), any())).thenReturn(new VersionPage(Map.of(BIKE, 2L), null));
        when(bikePort.getSnapshots("001", List.of(BIKE))).thenReturn(List.of(DeviceFixture.bike(BIKE, 2, null)));
        when(stationPort.listVersions(any(), any())).thenReturn(new VersionPage(Map.of(), null));
        clock.moveTo(START.plusDays(2).toZonedDateTime());

        reconcileCopies.execute();

        verify(rental).sendEvents(eq(BIKE), any(), any(), any());
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId)).containsEntry("bike_no", null);
    }

    @Test
    @DisplayName("F-SIM-11 E3 5단계 사본 대조에서 예약한 잠금을 하지 못한 자전거는 남기고 나머지를 반영한 뒤, 1시간 뒤 다시 한다")
    void reconcilesOthersWhenLockFails() {
        reconcileCopies.execute();
        app.devices().jdbc().sql("DELETE FROM pending_event").update();
        reserveLock();
        String encKeyId = breakSigning();
        when(bikePort.listVersions(any(), any())).thenReturn(new VersionPage(Map.of(), null));
        when(bikePort.listVersions(eq("001"), any()))
                .thenReturn(new VersionPage(Map.of(BIKE, 2L, "001-000999", 1L), null));
        when(bikePort.getSnapshots(eq("001"), any()))
                .thenReturn(List.of(DeviceFixture.bike(BIKE, 2, null), DeviceFixture.bike("001-000999", 1, null)));
        when(stationPort.listVersions(any(), any())).thenReturn(new VersionPage(Map.of(), null));
        OffsetDateTime reconciledAt = START.plusDays(2);
        clock.moveTo(reconciledAt.toZonedDateTime());

        reconcileCopies.execute();

        assertReservedLockKept();
        assertThat(app.devices().count("bike_copy WHERE bike_no = '001-000999'"))
                .isOne();
        assertThat(app.devices()
                        .count(
                                "copy_sync WHERE tenant_id = '001' AND source = 'BIKE' AND fail_count = 1 AND next_sync_at = '"
                                        + reconciledAt.plusHours(1) + "'"))
                .isOne();

        useEncKey(encKeyId);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);
        clock.moveTo(reconciledAt.plusHours(1).toZonedDateTime());
        reconcileCopies.execute();

        assertLockResultSentAndUnlinked(1);
        assertThat(app.devices().count("copy_sync WHERE tenant_id = '001' AND source = 'BIKE' AND fail_count = 0"))
                .isOne();
    }

    /** 대여 중인 자전거를 10분 뒤 도착해서 잠그게 한다. */
    private void reserveLock() {
        app.devices().open(deviceId);
        app.devices().addSession(deviceId, true);
        app.devices().startMoving(deviceId);
    }

    /** 서명할 수 없게 해 잠금을 실패시킨다. */
    private String breakSigning() {
        String encKeyId = String.valueOf(app.devices().device(deviceId).get("enc_key_id"));
        useEncKey("gone");
        return encKeyId;
    }

    private void useEncKey(String encKeyId) {
        app.devices()
                .jdbc()
                .sql("UPDATE virtual_device SET enc_key_id = ? WHERE device_id = ?")
                .params(encKeyId, deviceId)
                .update();
    }

    private void assertReservedLockKept() {
        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", BIKE)
                .containsEntry("lock_state", "OPEN");
        assertThat(app.devices().location(deviceId))
                .containsEntry("location_type", "MOVING")
                .containsEntry("is_lock_on_arrival", true);
        assertThat(app.session(deviceId)).containsEntry("rental_id", "R1");
        assertThat(app.devices().count("bike_copy WHERE bike_no = '" + BIKE + "' AND bike_version = 1"))
                .isOne();
    }

    /** 마지막으로 보낸 것이 그 대여의 잠금 결과이고, 그 뒤에 식별번호를 뗐다. */
    private void assertLockResultSentAndUnlinked(int sentCount) {
        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        verify(rental, times(sentCount)).sendEvents(eq(BIKE), any(), any(), events.capture());
        assertThat(events.getValue()).singleElement().satisfies(event -> {
            assertThat(TestRental.json(event).get("eventType").asString()).isEqualTo("LOCK_RESULT");
            assertThat(TestRental.json(event).get("rentalId").asString()).isEqualTo("R1");
        });
        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", null)
                .containsEntry("lock_state", "LOCKED");
        assertThat(app.pendingSeqs()).isEmpty();
    }

    /** EV-BIK-01을 받는다. */
    private void change(long version, @Nullable TestKeys keys) {
        change(BIKE, version, keys == null ? null : keys.publicKey());
    }

    private void change(String bikeNo, long version, @Nullable String publicKey) {
        handler.handle(bikeChanged(bikeNo, version, publicKey));
    }

    private static EventEnvelope bikeChanged(String bikeNo, long version, @Nullable String publicKey) {
        return EventEnvelopes.of("EV-BIK-01", "001", """
                {"bikeNo":"%s","tenantId":"001","bikeVersion":%d,"currentPublicKey":%s}""".formatted(
                        bikeNo, version, publicKey == null ? "null" : "\"" + publicKey + "\""));
    }
}
