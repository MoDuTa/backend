package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.TEMP_UNLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.LongStream;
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
class SendEventsTest {

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SendEvents sendEvents;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private String deviceId;

    @BeforeEach
    void createDevice() {
        clock.moveTo(START.toZonedDateTime());
        deviceId = app.createDevice();
    }

    @Test
    @DisplayName("S1 D-SIM-25 저장한 사건을 원문 그대로 순번 순으로 보내고, 서명 불일치 재현이어도 메시지는 원래 키로 서명하며, 확인받으면 지운다")
    void sendsStoredEvents() {
        app.devices().turnOn("DEVICE", deviceId, "SIGNATURE_MISMATCH");
        app.rent(RENTAL);
        List<String> stored =
                app.pendingEvents().stream().map(SignedValue::encodedSignature).toList();
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);

        assertThat(sendEvents.execute(deviceId)).isNull();

        ArgumentCaptor<SignedValue> message = ArgumentCaptor.captor();
        ArgumentCaptor<List<SignedValue>> events = ArgumentCaptor.captor();
        ArgumentCaptor<String> deviceKey = ArgumentCaptor.captor();
        verify(rental).sendEvents(eq(BIKE), deviceKey.capture(), message.capture(), events.capture());
        assertThat(Base64.getDecoder().decode(deviceKey.getValue())).isEqualTo(app.publicKey(deviceId));
        assertThat(TestRental.isSignedBy(app.publicKey(deviceId), message.getValue()))
                .isTrue();
        assertThat(TestRental.json(message.getValue()).toString())
                .isEqualTo("{\"bikeNo\":\"001-000123\",\"bootNo\":1,\"elapsedMs\":0,\"eventSeqs\":[1,2]}");
        assertThat(events.getValue()).extracting(SignedValue::encodedSignature).containsExactlyElementsOf(stored);
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId))
                .containsEntry("acked_seq", 2L)
                .containsEntry("next_event_send_at", null);
        assertThat(sendEvents.execute(deviceId)).isNull();
        verify(rental, times(1)).sendEvents(any(), any(), any(), any());
    }

    @Test
    @DisplayName("S1 3단계 rental이 일부만 확인하면 확인 순번까지만 지우고 남은 것을 이어서 보낸다")
    void continuesAfterPartialAck() {
        app.fillPending(deviceId, RENTAL, 250);
        List<List<Long>> sent = new ArrayList<>();
        doAnswer(call -> {
                    SignedValue message = call.getArgument(2);
                    List<Long> seqs = TestRental.json(message)
                            .get("eventSeqs")
                            .valueStream()
                            .map(seq -> seq.asLong())
                            .toList();
                    sent.add(seqs);
                    return seqs.getLast() == 100 ? 40L : seqs.getLast();
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());

        assertThat(sendEvents.execute(deviceId)).isNull();

        assertThat(sent).containsExactly(seqs(1, 100), seqs(41, 140), seqs(141, 240), seqs(241, 250));
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("S1 E1 LTE 끊김 재현이면 보내지 않고 쌓아 두며, 재현을 끄면 보낸다")
    void keepsEventsWhileLteIsDown() {
        app.rent(RENTAL);
        app.devices().turnOn("DEVICE", deviceId, "LTE_DOWN");

        assertThat(sendEvents.execute(deviceId)).isNull();
        verify(rental, never()).sendEvents(any(), any(), any(), any());
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().device(deviceId).get("next_event_send_at")).isNotNull();

        app.devices().jdbc().sql("DELETE FROM anomaly_setting").update();
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(2L);
        sendEvents.execute(deviceId);
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("S1 E2 rental이 응답하지 않거나 확인 순번이 나아가지 않으면 사건을 그대로 두고 까닭을 알린다")
    void keepsEventsWithoutAck() {
        app.rent(RENTAL);
        when(rental.sendEvents(any(), any(), any(), any()))
                .thenThrow(RemoteCallException.error("gateway", 404, "GWY_NOT_FOUND"));
        assertThat(sendEvents.execute(deviceId)).contains("404");

        reset(rental);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(0L);
        assertThat(sendEvents.execute(deviceId)).contains("확인 순번");
        verify(rental, times(1)).sendEvents(any(), any(), any(), any());

        assertThat(app.pendingSeqs()).containsExactly(1L, 2L);
        assertThat(app.devices().device(deviceId).get("next_event_send_at")).isNotNull();
    }

    @Test
    @DisplayName("S1 보내는 사이 생긴 사건은 지우지 않고 이어서 보내며, rental을 부르는 동안 트랜잭션과 단말의 잠금을 잡지 않는다")
    void keepsEventRecordedWhileSending() {
        app.rent(RENTAL);
        app.lock(deviceId);
        List<Long> acks = new ArrayList<>(List.of(2L, 3L));
        doAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    long ack = acks.removeFirst();
                    if (ack == 2) {
                        assertThat(app.request(
                                                TEMP_UNLOCK,
                                                RENTAL,
                                                AppFixture.proof(TestRental.SESSION_KEY, TEMP_UNLOCK, RENTAL, 1))
                                        .getEvidence())
                                .isNotNull();
                    }
                    return ack;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());

        assertThat(sendEvents.execute(deviceId)).isNull();

        assertThat(acks).isEmpty();
        assertThat(app.pendingSeqs()).isEmpty();
        assertThat(app.devices().device(deviceId)).containsEntry("acked_seq", 3L);
    }

    @Test
    @DisplayName("S1 다른 pod가 먼저 확인받은 뒤 늦게 온 작은 확인 순번은 무시하고, 붙인 순번보다 큰 확인 순번은 붙인 순번까지로 본다")
    void ignoresLateAck() {
        app.rent(RENTAL);
        doAnswer(call -> {
                    app.devices()
                            .jdbc()
                            .sql("UPDATE virtual_device SET acked_seq = 2")
                            .update();
                    app.devices().jdbc().sql("DELETE FROM pending_event").update();
                    return 1L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());
        assertThat(sendEvents.execute(deviceId)).isNull();
        assertThat(app.devices().device(deviceId)).containsEntry("acked_seq", 2L);

        app.fillPending(deviceId, RENTAL, 5);
        reset(rental);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(Long.MAX_VALUE);
        assertThat(sendEvents.execute(deviceId)).isNull();
        assertThat(app.devices().device(deviceId)).containsEntry("acked_seq", 5L);
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("S1 3단계 F-SIM-11 보내는 사이 식별번호를 뗐어도 확인 순번을 반영하고 다시 보낼 시각은 비워 둔다")
    void acknowledgesAfterUnlink() {
        app.rent(RENTAL);
        doAnswer(call -> {
                    app.devices().changeBike(BIKE, 2, null);
                    return 1L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());

        assertThat(sendEvents.execute(deviceId)).isNull();

        verify(rental, times(1)).sendEvents(any(), any(), any(), any());
        assertThat(app.pendingSeqs()).containsExactly(2L);
        assertThat(app.devices().device(deviceId))
                .containsEntry("bike_no", null)
                .containsEntry("acked_seq", 1L)
                .containsEntry("next_event_send_at", null);
    }

    private static List<Long> seqs(long first, long last) {
        return LongStream.rangeClosed(first, last).boxed().toList();
    }
}
