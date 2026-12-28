package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.port.DeviceMessagePort;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class ResendEventsTest {

    /** 실제 주기처럼 분이 바뀌고 조금 뒤에 돈다. */
    private static final OffsetDateTime RUN_AT = START.plusMinutes(5).plusSeconds(2);

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    ResendEvents resendEvents;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void start() {
        clock.moveTo(START.toZonedDateTime());
        app.registerServerKeys();
    }

    @Test
    @DisplayName("S1 E2 확인받지 못한 사건이 남은 단말만 1분마다 다시 보낸다")
    void resendsEveryMinute() {
        String waiting = app.devices().linked(bikeNo(1));
        app.devices().linked(bikeNo(2));
        app.fillPending(waiting, RENTAL, 1);
        when(rental.sendEvents(any(), any(), any(), any()))
                .thenThrow(RemoteCallException.noResponse("gateway", new IllegalStateException()));
        clock.moveTo(RUN_AT.toZonedDateTime());

        assertThat(resendEvents.execute()).isOne();
        assertThat(resendEvents.execute()).as("같은 분에는 다시 집지 않는다").isZero();
        assertThat(nextSendAt(waiting)).isEqualTo(START.plusMinutes(6).minusSeconds(5));

        // 다음 정각에 돌았지만 DB의 시계가 조금 늦다
        clock.moveTo(START.plusMinutes(6).minusNanos(20_000_000).toZonedDateTime());
        assertThat(resendEvents.execute()).isOne();
        assertThat(app.pendingSeqs()).containsExactly(1L);
        assertThat(nextSendAt(waiting)).isEqualTo(START.plusMinutes(7).minusSeconds(5));
    }

    @Test
    @DisplayName("S1 E2 단말 하나가 실패해도 나머지는 모두 보내고, 실패는 한 번 도는 동안 한 줄로 알린다")
    void continuesAfterFailure(CapturedOutput output) {
        List<String> deviceIds = createDevices(60);
        doAnswer(call -> switch (call.<String>getArgument(0)) {
                    case "001-000003" -> throw RemoteCallException.error("gateway", 410, null);
                    case "001-000004" -> throw new IllegalStateException("뜻밖의 오류");
                    default -> 1L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());
        clock.moveTo(RUN_AT.toZonedDateTime());

        assertThat(resendEvents.execute()).isEqualTo(60);

        assertThat(app.devices()
                        .jdbc()
                        .sql("SELECT device_id FROM pending_event")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(deviceIds.get(2), deviceIds.get(3));
        assertThat(output.getOut().lines().filter(line -> line.contains("확인받지 못한 단말이 있습니다")))
                .hasSize(1)
                .allSatisfy(line ->
                        assertThat(line).contains("60대").contains("001 gateway").contains("410"));
    }

    @Test
    @DisplayName("S1 E2 pod 두 개가 함께 돌아도 단말마다 한 번만 보낸다")
    void sharesDevicesBetweenPods() {
        createDevices(120);
        Queue<String> sent = new ConcurrentLinkedQueue<>();
        doAnswer(call -> {
                    sent.add(call.getArgument(0));
                    return 1L;
                })
                .when(rental)
                .sendEvents(any(), any(), any(), any());
        clock.moveTo(RUN_AT.toZonedDateTime());

        var outcomes = ConcurrentCalls.twice(resendEvents::execute);

        assertThat(outcomes.getFirst().value() + outcomes.getLast().value()).isEqualTo(120);
        assertThat(sent).hasSize(120).doesNotHaveDuplicates();
        assertThat(app.pendingSeqs()).isEmpty();
    }

    @Test
    @DisplayName("S1 E1 R-SIM-01 식별번호를 뗀 단말의 사건은 보내지 않고 남겨 두며 다른 단말을 막지 않는다")
    void skipsUnlinkedDevice() {
        List<String> deviceIds = createDevices(2);
        app.devices().changeBike(bikeNo(1), 2, null);
        when(rental.sendEvents(any(), any(), any(), any())).thenReturn(1L);
        clock.moveTo(RUN_AT.toZonedDateTime());

        assertThat(resendEvents.execute()).isOne();

        assertThat(app.devices().device(deviceIds.get(1))).containsEntry("acked_seq", 1L);
        assertThat(app.devices().count("pending_event")).isOne();
    }

    @Test
    @DisplayName("S1 3단계 한 단말에 1,000건 넘게 밀렸으면 한 번에 1,000건까지 보내고 나머지는 다음 주기에 이어서 보낸다")
    void continuesNextMinute() {
        String deviceId = app.devices().linked(bikeNo(1));
        app.fillPending(deviceId, RENTAL, 1_050);
        doAnswer(call -> app.pendingSeqs().getFirst() + 99).when(rental).sendEvents(any(), any(), any(), any());
        clock.moveTo(RUN_AT.toZonedDateTime());

        assertThat(resendEvents.execute()).isOne();
        assertThat(app.pendingSeqs()).hasSize(50).startsWith(1_001L);

        clock.moveTo(RUN_AT.plusMinutes(1).toZonedDateTime());
        assertThat(resendEvents.execute()).isOne();
        assertThat(app.pendingSeqs()).isEmpty();
    }

    private List<String> createDevices(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(number -> {
                    String deviceId = app.devices().linked(bikeNo(number));
                    app.fillPending(deviceId, RENTAL, 1);
                    return deviceId;
                })
                .toList();
    }

    private OffsetDateTime nextSendAt(String deviceId) {
        return ((Timestamp) app.devices().device(deviceId).get("next_event_send_at"))
                .toInstant()
                .atOffset(START.getOffset());
    }

    private static String bikeNo(int number) {
        return "001-%06d".formatted(number);
    }
}
