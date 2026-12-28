package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.TestKeys;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
class SendDueStatusReportsTest {

    @MockitoBean
    DeviceMessagePort rental;

    @Autowired
    SendDueStatusReports sendDueStatusReports;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    private final Queue<String> sent = new ConcurrentLinkedQueue<>();

    @BeforeEach
    void start() {
        clock.moveTo(START.toZonedDateTime());
        doAnswer(call -> {
                    sent.add(call.getArgument(0));
                    return 0L;
                })
                .when(rental)
                .sendStatusReport(any(), any(), any(), any());
    }

    @Test
    @DisplayName("F-SIM-10 2단계 단말마다 정해진 때에 10분마다 한 번 보내고, 식별번호를 뗀 단말은 건너뛴다")
    void reportsEveryTenMinutes() {
        String deviceId = createDevices(2).getFirst();
        app.devices().changeBike(bikeNo(2), 2, null);
        setNextReportAt(START.plusMinutes(3));

        moveTo(2);
        assertThat(sendDueStatusReports.execute()).as("아직 때가 되지 않았다").isZero();
        moveTo(3);
        assertThat(sendDueStatusReports.execute()).isOne();
        assertThat(nextReportAt(deviceId)).isEqualTo(START.plusMinutes(13));
        moveTo(12);
        assertThat(sendDueStatusReports.execute()).isZero();
        moveTo(13);
        assertThat(sendDueStatusReports.execute()).isOne();
        assertThat(sent).containsExactly(bikeNo(1), bikeNo(1));
    }

    @Test
    @DisplayName("F-SIM-10 2단계 D-SIM-42 밤새 꺼져 있다가 켜져도 한 번만 보내고 단말마다 흩어 둔 때를 지킨다")
    void skipsMissedReports() {
        String deviceId = createDevices(1).getFirst();
        setNextReportAt(START.plusMinutes(3).plusSeconds(7));

        moveTo(15 * 60);
        assertThat(sendDueStatusReports.execute()).isOne();
        assertThat(nextReportAt(deviceId))
                .isEqualTo(START.plusMinutes(15 * 60 + 3).plusSeconds(7));
        moveTo(15 * 60 + 1);

        assertThat(sendDueStatusReports.execute()).isZero();
        assertThat(sent).hasSize(1);
    }

    @Test
    @DisplayName("F-SIM-10 E3 한 대가 실패해도 나머지는 모두 보내고, 실패는 지자체와 까닭별 대수로 한 줄만 알린다")
    void continuesAfterFailure(CapturedOutput output) {
        createDevices(130);
        setNextReportAt(START);
        doAnswer(call -> {
                    String bikeNo = call.getArgument(0);
                    if (bikeNo.equals(bikeNo(3)) || bikeNo.equals(bikeNo(4))) {
                        throw RemoteCallException.error("gateway", 503, null);
                    }
                    if (bikeNo.equals(bikeNo(5))) {
                        throw new IllegalStateException("뜻밖의 오류");
                    }
                    sent.add(bikeNo);
                    return 0L;
                })
                .when(rental)
                .sendStatusReport(any(), any(), any(), any());

        assertThat(sendDueStatusReports.execute()).isEqualTo(130);

        assertThat(sent).hasSize(127).doesNotHaveDuplicates();
        assertThat(output.getOut().lines().filter(line -> line.contains("상태 보고를 보내지 못한 단말이 있습니다")))
                .hasSize(1)
                .allSatisfy(line -> assertThat(line)
                        .contains("130대")
                        .contains("503")
                        .contains("=2")
                        .contains("IllegalStateException=1"));
        moveTo(1);
        assertThat(sendDueStatusReports.execute()).as("다시 보내지 않고 다음 주기를 기다린다").isZero();
    }

    @Test
    @DisplayName("F-SIM-10 2단계 pod 두 개가 함께 돌아도 단말마다 한 번만 보낸다")
    void sharesDevicesBetweenPods() {
        createDevices(250);
        setNextReportAt(START);

        var outcomes = ConcurrentCalls.twice(sendDueStatusReports::execute);

        assertThat(outcomes.getFirst().value() + outcomes.getLast().value()).isEqualTo(250);
        assertThat(sent).hasSize(250).doesNotHaveDuplicates();
    }

    /** 1번부터 차례로 자전거에 이은 단말을 만든다. */
    private List<String> createDevices(int count) {
        TestKeys[] keys =
                IntStream.range(0, count).mapToObj(i -> TestKeys.create()).toArray(TestKeys[]::new);
        app.devices().load(keys);
        List<String> deviceIds = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            app.devices().changeBike(bikeNo(i + 1), 1, keys[i]);
            deviceIds.add(app.devices().deviceOf(keys[i]));
        }
        return deviceIds;
    }

    private void setNextReportAt(OffsetDateTime time) {
        app.devices()
                .jdbc()
                .sql("UPDATE virtual_device SET next_report_at = ? WHERE bike_no IS NOT NULL")
                .param(time)
                .update();
    }

    private OffsetDateTime nextReportAt(String deviceId) {
        return app.devices()
                .jdbc()
                .sql("SELECT next_report_at FROM virtual_device WHERE device_id = ?")
                .param(deviceId)
                .query((rs, row) -> rs.getObject(1, OffsetDateTime.class).withOffsetSameInstant(START.getOffset()))
                .single();
    }

    private void moveTo(int minutes) {
        clock.moveTo(START.plusMinutes(minutes).toZonedDateTime());
    }

    private static String bikeNo(int number) {
        return "001-%06d".formatted(number);
    }
}
