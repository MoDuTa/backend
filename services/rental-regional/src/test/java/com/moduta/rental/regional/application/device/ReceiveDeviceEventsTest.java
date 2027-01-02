package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand.SignedEvent;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.util.RawValue;

@CopyTest
class ReceiveDeviceEventsTest {

    private static final String OTHER_BIKE = "001-000002";
    private static final long HOUR = 3_600_000;
    private static final JsonMapper JSON = new JsonMapper();
    private static final Map<String, Object> GPS =
            Map.of("latitude", 37.5665, "longitude", 126.978, "horizontalErrorM", 8.5);

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    TestDevice device;

    @BeforeEach
    void register() {
        device = TestDevice.on(BIKE);
        applyBikeChange.execute(device.asset(1));
    }

    @Test
    @DisplayName("F-RNT-16 2·7단계 처음 받은 사건을 저장하고 확인 순번을 돌려준다")
    void storesEvents() {
        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(device.eventReport(
                3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR - 5_000), TestEvent.lockWithoutRental(2, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.row("SELECT * FROM device_event WHERE event_seq = 1"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("event_type", "LOCK_RESULT")
                .containsEntry("rental_id", null)
                .containsEntry("received_via", "LTE")
                .containsEntry("handling", "RECORDED");
        assertThat(fixture.row("SELECT * FROM device_cursor"))
                .containsEntry("bike_no", BIKE)
                .containsEntry("ack_seq", 2L)
                .containsEntry("last_boot_no", 3L);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("R-RNT-06 사건 시각은 받은 시각에서 경과 시간과 전송 지연 상한 10초를 뺀 기준점으로 계산한다(D-RNT-185)")
    void calculatesTime() {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR - 60_000)));

        assertThat(fixture.count("device_boot_anchor WHERE boot_from = '2026-12-24T07:59:50+09:00'"
                        + " AND boot_to = '2026-12-24T08:00:00+09:00'"))
                .isOne();
        assertThat(fixture.count("device_event WHERE occurred_from = '2026-12-24T08:58:50+09:00'"
                        + " AND occurred_to = '2026-12-24T08:59:00+09:00'"))
                .isOne();
    }

    @ParameterizedTest(name = "지연 {0}초")
    @CsvSource({
        "'4,1,30', 07:59:51, 08:00:01",
        "'5,14,1', 07:59:51, 08:00:01",
        "'5,1,14', 07:59:51, 08:00:01",
        "'5,14', 07:59:55, 08:00:05"
    })
    @DisplayName("R-RNT-06 같은 부팅의 메시지가 여러 개면 도착한 순서와 관계없이 가장 덜 늦게 온 메시지의 범위를 쓴다(D-RNT-185)")
    void usesLeastDelayedMessage(String delays, String from, String to) {
        // 부팅은 08:00:00이고 메시지는 09:00부터 1분 간격으로 보낸다
        int sent = 0;
        for (String delay : delays.split(",", -1)) {
            Duration sentAfter = Duration.ofMinutes(sent);
            send(
                    sentAfter.plusSeconds(Long.parseLong(delay)),
                    HOUR + sentAfter.toMillis(),
                    TestEvent.lockWithoutRental(sent + 1, 3, HOUR));
            sent++;
        }

        assertAnchor(from, to);
    }

    @Test
    @DisplayName("R-RNT-06 첫 메시지가 상한보다 늦게 왔으면 다음 메시지로 기준점과 먼저 저장한 사건의 시각을 바로잡는다(D-RNT-185)")
    void replacesWrongAnchor() {
        TestEvent first = TestEvent.lockWithoutRental(1, 3, HOUR);
        send(Duration.ofSeconds(60), HOUR, first);
        assertAnchor("08:00:50", "08:01:00");
        assertThat(eventTimes()).containsExactly("1 09:00:50~09:01:00");

        send(Duration.ofSeconds(121), HOUR + 120_000, TestEvent.lockWithoutRental(2, 3, HOUR + 60_000));
        assertAnchor("07:59:51", "08:00:01");
        assertThat(eventTimes()).containsExactly("1 08:59:51~09:00:01", "2 09:00:51~09:01:01");

        // 첫 사건을 다시 받아도 그대로다
        send(Duration.ofSeconds(181), HOUR + 180_000, first);
        assertThat(eventTimes()).containsExactly("1 08:59:51~09:00:01", "2 09:00:51~09:01:01");
        assertThat(fixture.row("SELECT * FROM device_cursor")).containsEntry("ack_seq", 2L);
        assertThat(fixture.count("device_event WHERE event_seq = 1 AND received_at = '2026-12-24T09:01:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("R-RNT-06 기준점을 바로잡아도 판정에 이미 쓴 사건과 다른 부팅의 사건은 시각을 바꾸지 않는다")
    void keepsJudgedEventTime() {
        send(Duration.ofSeconds(60), HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));
        send(Duration.ofSeconds(60), HOUR, TestEvent.lockWithoutRental(2, 2, HOUR));
        fixture.jdbc()
                .sql("UPDATE device_event SET handling = 'APPLIED' WHERE event_seq = 1")
                .update();

        send(Duration.ofSeconds(121), HOUR + 120_000, TestEvent.lockWithoutRental(3, 3, HOUR));

        assertThat(eventTimes()).containsExactly("1 09:00:50~09:01:00", "2 -", "3 08:59:51~09:00:01");
    }

    @Test
    @DisplayName("R-RNT-06 기준점이 없는 앞 부팅의 사건은 시각을 비워 저장한다")
    void leavesUnknownTime() {
        receiveDeviceEvents.execute(device.eventReport(4, 1_000, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(fixture.row("SELECT * FROM device_event"))
                .containsEntry("occurred_from", null)
                .containsEntry("occurred_to", null);
    }

    @Test
    @DisplayName("R-RNT-06 재부팅 뒤의 메시지보다 늦게 온 재부팅 전 메시지로는 기준점을 만들지 않고 사건 시각을 비워 둔다(D-RNT-185)")
    void leavesUnknownTimeOfPreviousBoot() {
        receiveDeviceEvents.execute(device.eventReport(4, 1_000));

        // 재부팅 전에 보낸 두 메시지가 3시간 뒤에 온다
        send(Duration.ofHours(3), HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));
        ReceiveDeviceMessageResult result =
                send(Duration.ofHours(3), HOUR + 1_000, TestEvent.lockWithoutRental(2, 3, HOUR + 1_000));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(eventTimes()).containsExactly("1 -", "2 -");
        assertThat(fixture.texts("SELECT boot_no::text FROM device_boot_anchor"))
                .containsExactly("4");
    }

    @Test
    @DisplayName("R-RNT-06 재부팅 전에 이미 받은 메시지가 있으면, 재부팅 뒤에 온 그 부팅의 메시지로도 기준점과 사건 시각을 바로잡는다(D-RNT-185)")
    void refinesAnchorOfPreviousBoot() {
        send(Duration.ofSeconds(60), HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));
        clock.moveTo(START.plusSeconds(120).toZonedDateTime());
        receiveDeviceEvents.execute(device.eventReport(4, 1_000));

        // 부팅 3에서 09:02:00에 보낸 메시지가 1초 만에 온다
        send(Duration.ofSeconds(121), HOUR + 120_000, TestEvent.lockWithoutRental(2, 3, HOUR + 60_000));
        assertThat(eventTimes()).containsExactly("1 08:59:51~09:00:01", "2 09:00:51~09:01:01");

        // 더 늦게 온 메시지는 기준점을 뒤로 옮기지 않는다
        send(Duration.ofHours(3), HOUR + 121_000, TestEvent.lockWithoutRental(3, 3, HOUR + 60_000));
        assertThat(eventTimes()).containsExactly("1 08:59:51~09:00:01", "2 09:00:51~09:01:01", "3 09:00:51~09:01:01");
    }

    @Test
    @DisplayName("F-RNT-16 E3 몇 시간 뒤 늦게 도착한 사건도 저장하고, 시각은 도착 시각과 무관하게 계산한다")
    void acceptsLateEvent() {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        clock.advance(Duration.ofHours(5));

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(
                device.eventReport(3, 6 * HOUR, TestEvent.lockWithoutRental(2, 3, HOUR + 60_000)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(fixture.count("device_event WHERE event_seq = 2 AND occurred_to = '2026-12-24T09:01:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-16 7단계 응답을 못 받은 단말이 같은 사건을 다시 보내면 한 번만 저장하고 같은 확인 순번을 준다")
    void storesOnce() {
        ReceiveDeviceMessageCommand report = device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));

        receiveDeviceEvents.execute(report);
        ReceiveDeviceMessageResult again = receiveDeviceEvents.execute(report);

        assertThat(again.getAckSeq()).isEqualTo(1);
        assertThat(fixture.count("device_event")).isOne();
    }

    @Test
    @DisplayName("부록 B.1 확인 순번은 빈 곳에서 멈추고, 빈 사건이 오면 이어서 올라간다")
    void stopsAtGap() {
        ReceiveDeviceMessageResult withGap = receiveDeviceEvents.execute(device.eventReport(
                3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR), TestEvent.lockWithoutRental(3, 3, HOUR)));
        assertThat(withGap.getAckSeq()).isEqualTo(1);

        ReceiveDeviceMessageResult filled =
                receiveDeviceEvents.execute(device.eventReport(3, HOUR + 1, TestEvent.lockWithoutRental(2, 3, HOUR)));
        assertThat(filled.getAckSeq()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-RNT-16 E1 사건 하나의 서명이 틀리면 그 사건만 버리고, 확인 순번은 버린 사건을 넘어간다")
    void discardsBadEvent() {
        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(device.eventReport(
                3,
                HOUR,
                TestEvent.lockWithoutRental(3, 3, HOUR),
                TestEvent.lockWithoutRental(2, 3, HOUR).signedBy(TestDevice.on(BIKE)),
                TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(3);
        assertThat(result.getDiscardedSeqs()).containsExactly(2L);
        assertThat(fixture.texts("SELECT event_seq::text FROM device_event ORDER BY event_seq"))
                .containsExactly("1", "3");
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "BAD_SIGNATURE")
                .containsEntry("bike_no", BIKE);
        assertThat(evidence()).containsEntry("reason", "EVENT_SIGNATURE").containsEntry("eventSeq", 2);
    }

    @Test
    @DisplayName("F-RNT-16 7단계 버린 사건을 다시 보내면 같은 순번을 버렸다고 답하고, 기록과 이상 건은 늘리지 않는다")
    void discardsAgain() {
        ReceiveDeviceMessageCommand report = device.eventReport(
                3,
                HOUR,
                TestEvent.lockWithoutRental(1, 3, HOUR).signedBy(TestDevice.on(BIKE)),
                TestEvent.of(2, "SESSION_END", "001-NONE", null, 3, HOUR));
        receiveDeviceEvents.execute(report);

        ReceiveDeviceMessageResult again = receiveDeviceEvents.execute(report);

        assertThat(again.getAckSeq()).isEqualTo(2);
        assertThat(again.getDiscardedSeqs()).containsExactly(1L, 2L);
        assertThat(fixture.count("device_event")).isOne();
        assertThat(fixture.texts("SELECT anomaly_type FROM anomaly ORDER BY anomaly_type"))
                .containsExactly("BAD_SIGNATURE", "NOT_OWNED");
    }

    @Test
    @DisplayName("부록 B.1 다른 자전거의 대여 번호나 다른 대여의 요청 번호가 담긴 사건은 소속 오류로 버린다")
    void discardsNotOwned() {
        applyBikeChange.execute(TestDevice.on(OTHER_BIKE).asset(1));
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");
        fixture.addRental("001-R2", OTHER_BIKE, "U2", "RIDING");
        addTempUnlock("001-T2", "001-R2");

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(device.eventReport(
                3,
                HOUR,
                TestEvent.of(1, "LOCK_RESULT", "001-R2", null, 3, HOUR),
                TestEvent.of(2, "UNLOCK_EXEC", "001-R1", "001-T2", 3, HOUR),
                TestEvent.of(3, "SESSION_END", "001-NONE", null, 3, HOUR)));

        assertThat(result.getDiscardedSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(result.getAckSeq()).isEqualTo(3);
        assertThat(fixture.texts("SELECT handling FROM device_event"))
                .containsExactly("NOT_OWNED", "NOT_OWNED", "NOT_OWNED");
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "NOT_OWNED")
                .containsEntry("related_id", "001-R2");
    }

    @Test
    @DisplayName("D-RNT-189 단말을 옮긴 뒤 온 앞 자전거의 사건은 버리지 않고 그 대여의 자전거로 저장하며, 수신 시각은 새 자전거에만 남긴다")
    void acceptsEventOfPreviousBike() {
        fixture.addRental("001-R1", BIKE, device.publicKey(), "U1", "RIDING");
        TestDevice moved = moveToOtherBike();

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(moved.eventReport(
                3,
                HOUR,
                TestEvent.of(1, "SESSION_END", "001-R1", null, 3, HOUR - 2_000),
                TestEvent.lockWithoutRental(2, 3, HOUR - 1_000)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.texts("SELECT event_seq || ' ' || bike_no || ' ' || handling FROM device_event ORDER BY 1"))
                .containsExactly("1 " + BIKE + " RECORDED", "2 " + OTHER_BIKE + " RECORDED");
        assertThat(fixture.texts("SELECT bike_no FROM bike_last_seen")).containsExactly(OTHER_BIKE);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("D-RNT-189 단말을 옮긴 뒤 온 앞 자전거의 사건도 버리지 않고 앞 자전거의 대여로 판정한다")
    void judgesEventOfPreviousBike() {
        fixture.addRental("001-R1", BIKE, device.publicKey(), "U1", "RIDING");
        setRiding("001-R1");
        addTempUnlock("001-T1", "001-R1");
        TestDevice moved = moveToOtherBike();

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(moved.eventReport(
                3,
                HOUR,
                TestEvent.of(1, "UNLOCK_EXEC", "001-R1", "001-T1", 3, HOUR),
                TestEvent.of(2, "LOCK_RESULT", "001-R1", null, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.texts("SELECT bike_no || ':' || handling FROM device_event ORDER BY event_seq"))
                .containsExactly(BIKE + ":RECORDED", BIKE + ":APPLIED");
        assertThat(fixture.row("SELECT * FROM bike_usage WHERE bike_no = '%s'".formatted(BIKE)))
                .containsEntry("usage_status", "TEMP_LOCKED");
        assertThat(fixture.texts("SELECT anomaly_type || ':' || bike_no FROM anomaly"))
                .containsExactly("BEACON_NOT_INSTALLED:" + BIKE);
    }

    @Test
    @DisplayName("D-RNT-189 옮긴 단말이 보냈어도 다른 단말이 승인한 앞 자전거의 대여나 다른 대여의 요청 번호가 담긴 사건은 소속 오류로 버린다")
    void discardsNotOwnedFromMovedDevice() {
        fixture.addRental("001-R1", BIKE, device.publicKey(), "U1", "ENDED");
        fixture.addRental("001-R2", BIKE, TestDevice.on(BIKE).publicKey(), "U2", "RIDING");
        addTempUnlock("001-T2", "001-R2");
        TestDevice moved = moveToOtherBike();

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(moved.eventReport(
                3,
                HOUR,
                TestEvent.of(1, "LOCK_RESULT", "001-R2", null, 3, HOUR),
                TestEvent.of(2, "UNLOCK_EXEC", "001-R1", "001-T2", 3, HOUR)));

        assertThat(result.getDiscardedSeqs()).containsExactly(1L, 2L);
        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(fixture.texts("SELECT bike_no || ' ' || handling FROM device_event"))
                .containsExactly(OTHER_BIKE + " NOT_OWNED", OTHER_BIKE + " NOT_OWNED");
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "NOT_OWNED")
                .containsEntry("bike_no", OTHER_BIKE);
    }

    @Test
    @DisplayName("D-RNT-75 세션 종료는 기록만 한다")
    void recordsSessionEnd() {
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(
                device.eventReport(3, HOUR, TestEvent.of(1, "SESSION_END", "001-R1", null, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertThat(fixture.row("SELECT * FROM device_event"))
                .containsEntry("handling", "RECORDED")
                .containsEntry("rental_id", "001-R1");
    }

    @Test
    @DisplayName("F-RNT-16 2단계 임시잠금 해제 사건은 대여 중으로 반영하고 확인해 준다")
    void judgesTempUnlock() {
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");
        setRiding("001-R1");
        addTempUnlock("001-T1", "001-R1");

        ReceiveDeviceMessageResult result = receiveDeviceEvents.execute(device.eventReport(
                3,
                HOUR,
                TestEvent.lockWithoutRental(1, 3, HOUR),
                TestEvent.of(2, "UNLOCK_EXEC", "001-R1", "001-R1", 3, HOUR),
                TestEvent.of(3, "UNLOCK_RESULT", "001-R1", "001-T1", 3, HOUR),
                TestEvent.of(4, "SESSION_END", "001-R1", null, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(4);
        assertThat(result.getDiscardedSeqs()).isEmpty();
        assertThat(fixture.texts("SELECT handling FROM device_event ORDER BY event_seq"))
                .containsExactly("RECORDED", "RECORDED", "APPLIED", "RECORDED");
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("state_event_seq", 3L);
        assertThat(fixture.count("anomaly")).isZero();
    }

    @Test
    @DisplayName("F-RNT-16 3단계 사건 메시지도 위치 확인 시각과 LTE 수신 시각을 단말이 보낸 시각으로 갱신한다")
    void touchesLastSeen() {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(fixture.count("bike_last_seen WHERE located_at = '2026-12-24T09:00:00+09:00'"
                        + " AND lte_received_at = located_at AND last_latitude IS NULL AND is_locked IS NULL"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-16 3·6단계 먼저 보낸 사건 메시지가 늦게 오면 수신 시각을 되돌리지 않고 LTE 이상도 풀지 않는다")
    void ignoresOlderMessage() {
        clock.advance(Duration.ofMinutes(1));
        receiveDeviceEvents.execute(device.eventReport(3, HOUR + 60_000, TestEvent.lockWithoutRental(1, 3, HOUR)));
        faultLte(1, 0);

        ReceiveDeviceMessageResult result =
                receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(2, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:01:00+09:00'"))
                .isOne();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
    }

    @Test
    @DisplayName("F-RNT-16 3·6단계 재부팅 전 사건 메시지가 늦게 오면 사건만 저장하고 수신 시각과 LTE 이상은 그대로 둔다")
    void ignoresMessageFromPreviousBoot() {
        // 부팅 3의 기준점이 없어 09:00:08에 온 메시지를 언제 보냈는지 알 수 없다
        clock.advance(Duration.ofSeconds(5));
        receiveDeviceEvents.execute(device.eventReport(4, 1_000, TestEvent.lockWithoutRental(2, 4, 500)));
        faultLte(1, 0);

        clock.advance(Duration.ofSeconds(3));
        ReceiveDeviceMessageResult result =
                receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(2);
        assertThat(fixture.row("SELECT * FROM device_cursor")).containsEntry("last_boot_no", 4L);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:00:05+09:00'"
                        + " AND located_at = lte_received_at"))
                .isOne();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("D-RNT-188 보낸 지 25분이 지나 도착한 사건 메시지는 사건만 처리하고, LTE 이상은 최신 메시지가 와야 한 번 푼다")
    void keepsLteFaultOnLateMessage() {
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 2, 5);
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        faultLte(1, 0);

        // 09:10에 보낸 메시지가 25분 뒤인 09:35에 온다
        clock.advance(Duration.ofMinutes(35));
        long lateMs = HOUR + Duration.ofMinutes(10).toMillis();
        ReceiveDeviceMessageResult late =
                receiveDeviceEvents.execute(device.eventReport(3, lateMs, TestEvent.lockWithoutRental(2, 3, lateMs)));

        assertThat(late.getAckSeq()).isEqualTo(2);
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();

        // 09:10:01에 보낸 메시지는 아직 25분이 지나지 않았다
        ReceiveDeviceMessageCommand recent =
                device.eventReport(3, lateMs + 1_000, TestEvent.lockWithoutRental(3, 3, lateMs));
        receiveDeviceEvents.execute(recent);
        receiveDeviceEvents.execute(recent);

        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("D-RNT-188 기준점이 없는 부팅의 첫 메시지는 얼마나 늦었는지 알 수 없어, 늦게 왔어도 받은 때 보낸 것으로 보고 LTE 이상을 푼다")
    void clearsLteFaultOnLateFirstMessage() {
        faultLte(1, 0);

        // 09:10에 보낸 메시지가 09:40에 온다
        send(Duration.ofMinutes(40), HOUR + Duration.ofMinutes(10).toMillis());

        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "CLEARED");
        assertThat(fixture.count("bike_last_seen WHERE lte_received_at = '2026-12-24T09:40:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("F-RNT-16 6단계 LTE 이상을 지정한 자전거면 해제로 바꾸고 새 순번의 EV-RNT-10을 한 번 보낸다(D-RNT-104)")
    void clearsLteFault() {
        faultLte(2, 0);
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET ops_alerted_at = ?")
                .param(START)
                .update();

        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        receiveDeviceEvents.execute(device.eventReport(3, HOUR + 1, TestEvent.lockWithoutRental(2, 3, HOUR)));

        assertThat(fixture.restriction(BIKE, 2))
                .containsEntry("status", "CLEARED")
                .containsEntry("clear_seq", 3L)
                .containsEntry("ops_alerted_at", null);
        assertThat(fixture.count("usage_restriction WHERE next_send_at = '2026-12-24T09:10:00+09:00'"))
                .isOne();
        assertThat(fixture.row("SELECT * FROM bike_usage")).containsEntry("lte_fault_at", null);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.topic()).isEqualTo("001.rental.bike-restriction-requested");
                    assertThat(event.messageKey()).isEqualTo(BIKE);
                    assertThat(event.schemaVersion()).isEqualTo(1);
                    assertThat(event.payload())
                            .isEqualTo(
                                    json("{\"bikeNo\":\"001-000001\",\"reasonType\":\"LTE_FAULT\",\"action\":\"CLEAR\","
                                            + "\"setSeq\":3,\"occurredAt\":\"2026-12-24T09:00:00+09:00\"}"));
                });
    }

    @Test
    @DisplayName("R-RNT-14 bike가 반영하기 전에 LTE 이상이 풀려 다시 빌려줄 수 있게 되면 재고를 늘리고 EV-RNT-05를 보낸다")
    void restoresStock() {
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 2, 5);
        faultLte(1, 0);

        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 3);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05"))
                .extracting(event -> event.payload().get("changedAt").asString())
                .containsExactly("2026-12-24T09:00:00+09:00");
    }

    @Test
    @DisplayName("R-RNT-14 LTE 이상이 풀려도 반영을 기다리는 다른 제한이 있으면 재고를 바꾸지 않는다")
    void keepsStockWhileRestricted() {
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 2, 5);
        faultLte(1, 0);
        fixture.restrict(BIKE, "BREAKDOWN_REPORT", null, 1);

        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-05")).isEmpty();
    }

    @Test
    @DisplayName("R-RNT-14 bike가 이미 반영한 LTE 이상이면 해제만 요청하고, 재고는 bike가 운영으로 바꾼 뒤에 늘린다")
    void leavesStockToBike() {
        applyBikeChange.execute(
                BikeSnapshot.of("001", BIKE, 2L, "DEVICE_CHECK", device.publicKey(), null, null, List.of()));
        fixture.placeIdle(BIKE, STATION);
        fixture.setStock(STATION, 2, 5);
        faultLte(1, 1);

        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(fixture.restriction(BIKE, 1)).containsEntry("clear_seq", 2L);
        assertThat(fixture.row("SELECT * FROM station_stock")).containsEntry("available_count", 2);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-10")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-16 1단계 만료 전 이전 키로 온 메시지는 사건만 저장하고 수신 시각과 LTE 이상은 그대로 둔다(D-RNT-186)")
    void acceptsPreviousKey() {
        TestDevice replaced = device;
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(replaced, START.plusMinutes(1), 2));
        faultLte(1, 0);

        ReceiveDeviceMessageResult result =
                receiveDeviceEvents.execute(replaced.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));

        assertThat(result.getAckSeq()).isEqualTo(1);
        assertThat(fixture.count("device_event")).isOne();
        assertThat(fixture.count("bike_last_seen")).isZero();
        assertThat(fixture.restriction(BIKE, 1)).containsEntry("status", "ACTIVE");
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-16 E1 만료된 이전 키는 만료 시각부터 거절하고 이상 건을 남긴다(D-RNT-146)")
    void rejectsExpiredKey() {
        TestDevice replaced = device;
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(replaced, START, 2));

        assertRejected(
                replaced.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)),
                RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID,
                "EXPIRED_KEY");
    }

    @Test
    @DisplayName("F-RNT-16 E1 사본에 없는 키로 서명한 메시지는 거절하고 이상 건을 남긴다(D-RNT-105)")
    void rejectsUnknownKey() {
        assertRejected(
                TestDevice.on(BIKE).eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)),
                RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID,
                "UNKNOWN_KEY");
    }

    @Test
    @DisplayName("F-RNT-16 E1 분실·탈취로 사본에서 키를 뺀 단말의 메시지는 거절하고 이상 건을 남긴다(D-RNT-105)")
    void rejectsRemovedKey() {
        applyBikeChange.execute(BikeSnapshot.of("001", BIKE, 2L, "ACTIVE", null, null, null, List.of()));

        assertRejected(
                device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)),
                RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID,
                "UNKNOWN_KEY");
    }

    @Test
    @DisplayName("F-RNT-16 E1 현재 키를 적었어도 메시지의 서명이 틀리면 거절하고 이상 건을 남긴다")
    void rejectsBadSignature() {
        ReceiveDeviceMessageCommand forged =
                TestDevice.on(BIKE).eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));

        assertRejected(
                ReceiveDeviceMessageCommand.builder()
                        .bikeNo(BIKE)
                        .deviceKey(device.publicKey())
                        .signedPayload(forged.getSignedPayload())
                        .signature(forged.getSignature())
                        .events(forged.getEvents())
                        .build(),
                RentalErrorCode.RNT_DEVICE_SIGNATURE_INVALID,
                "MESSAGE_SIGNATURE");
    }

    @Test
    @DisplayName("F-RNT-16 E2 등록되지 않은 자전거의 메시지는 버리고 이상 건을 남긴다")
    void rejectsUnknownBike() {
        assertRejected(
                TestDevice.on(OTHER_BIKE).eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)),
                RentalErrorCode.RNT_BIKE_NOT_FOUND,
                "UNKNOWN_BIKE");
    }

    @Test
    @DisplayName("D-RNT-187 같은 자전거의 서명 불일치는 한국 시각으로 하루 한 건만 남긴다")
    void leavesOneAnomalyPerDay() {
        ReceiveDeviceMessageCommand rejected =
                TestDevice.on(BIKE).eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> receiveDeviceEvents.execute(rejected)).isInstanceOf(BusinessException.class);
        }
        assertThat(fixture.count("anomaly")).isOne();

        clock.moveTo(START.plusDays(1).withHour(0).toZonedDateTime());
        assertThatThrownBy(() -> receiveDeviceEvents.execute(rejected)).isInstanceOf(BusinessException.class);
        assertThat(fixture.texts("SELECT dedupe_key FROM anomaly ORDER BY dedupe_key"))
                .containsExactly("BAD_SIGNATURE:001-000001:2026-12-24", "BAD_SIGNATURE:001-000001:2026-12-25");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "bikeNo, 001-000002",
        "bootNo, -1",
        "bootNo, 1.5",
        "elapsedMs, 9223372036854775807",
        "elapsedMs, text",
        "eventSeqs, 1"
    })
    @DisplayName("API-RNT-11 서명은 맞지만 푼 항목이 계약과 다르면 400이고 아무것도 저장하지 않는다")
    void rejectsInvalidReport(String field, String value) {
        TestEvent event = TestEvent.lockWithoutRental(1, 3, HOUR);
        Map<String, Object> body = device.reportBody(3, HOUR, event);
        body.put(field, value.matches("-?[0-9.]+") ? new BigDecimal(value) : value);

        assertInvalid(device.message(body, event));
    }

    @Test
    @DisplayName("API-RNT-11 eventSeqs와 사건의 개수·순번이 다르거나 순번이 겹치면 400이다")
    void rejectsMismatchedEvents() {
        TestEvent first = TestEvent.lockWithoutRental(1, 3, HOUR);
        TestEvent second = TestEvent.lockWithoutRental(2, 3, HOUR);

        assertInvalid(device.message(device.reportBody(3, HOUR, first, second), first));
        assertInvalid(device.message(device.reportBody(3, HOUR, first, second), second, first));
        assertInvalid(device.eventReport(3, HOUR, first, first));
    }

    @Test
    @DisplayName("API 명세서 1.3 사건의 종류나 번호가 계약과 다르면 400이다")
    void rejectsInvalidEvent() {
        TestEvent lock = TestEvent.lockWithoutRental(1, 3, HOUR);

        assertInvalidEvent(lock.with("eventType", "UNKNOWN"));
        assertInvalidEvent(TestEvent.of(1, "UNLOCK_EXEC", "001-R1", null, 3, HOUR));
        assertInvalidEvent(TestEvent.of(1, "LOCK_RESULT", null, "001-R1", 3, HOUR));
        assertInvalidEvent(TestEvent.of(1, "SESSION_END", null, null, 3, HOUR));
        assertInvalidEvent(lock.with("rentalId", "x".repeat(41)));
        assertInvalidEvent(lock.without("rentalId"));
        assertInvalidEvent(lock.without("requestId"));
        assertInvalidEvent(lock.with("content", null));
    }

    @ParameterizedTest(name = "{0}의 {1}")
    @CsvSource({
        "UNLOCK_EXEC, purpose",
        "UNLOCK_EXEC, deviceNonce",
        "UNLOCK_RESULT, purpose",
        "UNLOCK_RESULT, result",
        "UNLOCK_RESULT, deviceNonce",
        "TEMP_UNLOCK, result",
        "LOCK_RESULT, isLeverLocked",
        "LOCK_RESULT, isSessionDiscarded",
        "LOCK_RESULT, beacon",
        "LOCK_RESULT, otherBeacon",
        "LOCK_RESULT, gps",
        "SESSION_END, reason"
    })
    @DisplayName("API 명세서 1.3 사건 종류마다 있어야 할 내용이 빠지면 400이고 아무것도 저장하지 않는다")
    void requiresContent(String eventType, String field) {
        assertInvalidEvent(rented(eventType).withoutContent(field));
    }

    @Test
    @DisplayName("API 명세서 1.3 사건 내용의 타입이나 값이 계약과 다르면 400이다")
    void rejectsInvalidContent() {
        assertInvalidEvent(rented("UNLOCK_EXEC").withContent("purpose", "STATUS_CHECK"));
        assertInvalidEvent(rented("UNLOCK_EXEC").withContent("deviceNonce", null));
        assertInvalidEvent(rented("UNLOCK_EXEC").withContent("deviceNonce", "%"));
        assertInvalidEvent(rented("UNLOCK_EXEC").withContent("deviceNonce", "AAAA"));
        assertInvalidEvent(rented("UNLOCK_RESULT").withContent("result", "NONE"));
        assertInvalidEvent(rented("TEMP_UNLOCK").withContent("result", "OPEN"));
        assertInvalidEvent(rented("LOCK_RESULT").withContent("isLeverLocked", "true"));
        assertInvalidEvent(rented("LOCK_RESULT").withContent("isSessionDiscarded", null));
        assertInvalidEvent(
                rented("LOCK_RESULT").withContent("beacon", Map.of("tenantId", "001", "beaconId", "001-B017")));
        assertInvalidEvent(rented("LOCK_RESULT")
                .withContent("otherBeacon", Map.of("tenantId", "002", "beaconId", "002-B001", "rssi", 21)));
        assertInvalidEvent(rented("LOCK_RESULT").withContent("gps", null));
        assertInvalidEvent(
                rented("LOCK_RESULT").withContent("gps", List.of(Map.of("latitude", 37.5665, "longitude", 126.978))));
        assertInvalidEvent(rented("LOCK_RESULT").withContent("gps", Collections.nCopies(6, GPS)));
        assertInvalidEvent(rented("SESSION_END").withContent("reason", "TIMEOUT"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"\\u0000\"",
                "{\"list\": [\"a\\u0000b\"]}",
                "{\"\\u0000\": 1}",
                "\"\\ud800\"",
                "\"\\udc00\\ud800\""
            })
    @DisplayName("API-RNT-11 사건 내용의 모르는 항목에 DB가 담지 못하는 문자가 있으면 400이고 아무것도 저장하지 않는다")
    void rejectsUnstorableContent(String extra) {
        assertInvalidEvent(TestEvent.lockWithoutRental(1, 3, HOUR).withContent("extra", new RawValue(extra)));
    }

    @Test
    @DisplayName("API-RNT-11 사건 내용의 모르는 항목은 그대로 저장한다")
    void keepsUnknownContent() {
        String extra = "\"역슬래시 \\\\u0000 \\ud83d\\udeb2\"";

        receiveDeviceEvents.execute(device.eventReport(
                3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR).withContent("extra", new RawValue(extra))));

        assertThat(fixture.row("SELECT content ->> 'extra' AS extra FROM device_event"))
                .containsEntry("extra", "역슬래시 \\u0000 \ud83d\udeb2");
    }

    @Test
    @DisplayName("API-RNT-11 내용이 빠진 사건이 섞이면 확인 순번이 그대로라, 단말이 기록을 지우지 않고 바로잡아 다시 보낼 수 있다")
    void keepsAckOnInvalidContent() {
        receiveDeviceEvents.execute(device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        TestEvent second = TestEvent.lockWithoutRental(2, 3, HOUR);
        TestEvent broken = TestEvent.lockWithoutRental(3, 3, HOUR).withoutContent("isLeverLocked");

        assertThatThrownBy(() -> receiveDeviceEvents.execute(device.eventReport(3, HOUR + 1, second, broken)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
        assertThat(fixture.row("SELECT * FROM device_cursor")).containsEntry("ack_seq", 1L);
        assertThat(fixture.count("device_event")).isOne();

        ReceiveDeviceMessageResult resent = receiveDeviceEvents.execute(
                device.eventReport(3, HOUR + 2, second, TestEvent.lockWithoutRental(3, 3, HOUR)));
        assertThat(resent.getAckSeq()).isEqualTo(3);
    }

    @Test
    @DisplayName("API 명세서 1.3 장치 번호에 한글이 든 비콘도 Station이 정한 번호라 받는다")
    void acceptsKoreanBeacon() {
        TestEvent lock = TestEvent.lockWithoutRental(1, 3, HOUR)
                .withContent("beacon", Map.of("tenantId", "001", "beaconId", "001-가1", "rssi", -55));

        assertThat(receiveDeviceEvents
                        .execute(device.eventReport(3, HOUR, lock))
                        .getAckSeq())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("API 명세서 1.3 비콘을 인식하지 못했고 GPS도 없는 잠금 결과는 받는다")
    void acceptsLockWithoutPosition() {
        TestEvent lock = TestEvent.lockWithoutRental(1, 3, HOUR)
                .withContent("beacon", null)
                .withContent("gps", List.of());

        assertThat(receiveDeviceEvents
                        .execute(device.eventReport(3, HOUR, lock))
                        .getAckSeq())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("API-RNT-11 서명한 원문이나 서명이 Base64가 아니면 400이고 이상 건도 남기지 않는다")
    void rejectsNonBase64() {
        ReceiveDeviceMessageCommand valid = device.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR));
        SignedEvent event = valid.getEvents().getFirst();

        assertInvalid(command("%", valid.getSignature(), event));
        assertInvalid(command(valid.getSignedPayload(), "%", event));
        assertInvalid(command(
                valid.getSignedPayload(),
                valid.getSignature(),
                SignedEvent.builder()
                        .signedPayload(event.getSignedPayload())
                        .signature("%")
                        .build()));
        assertThat(fixture.count("anomaly")).isZero();
    }

    private ReceiveDeviceMessageCommand command(String signedPayload, String signature, SignedEvent event) {
        return ReceiveDeviceMessageCommand.builder()
                .bikeNo(BIKE)
                .deviceKey(device.publicKey())
                .signedPayload(signedPayload)
                .signature(signature)
                .events(List.of(event))
                .build();
    }

    private static TestEvent rented(String eventType) {
        return TestEvent.of(1, eventType, "001-R1", eventType.matches("UNLOCK_.*") ? "001-R1" : null, 3, HOUR);
    }

    private void assertInvalidEvent(TestEvent event) {
        assertInvalid(device.eventReport(3, HOUR, event));
    }

    private void assertInvalid(ReceiveDeviceMessageCommand command) {
        assertThatThrownBy(() -> receiveDeviceEvents.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_INVALID_REQUEST));
        assertThat(fixture.count("device_cursor")).isZero();
        assertThat(fixture.count("device_event")).isZero();
        assertThat(fixture.count("bike_last_seen")).isZero();
    }

    private void assertRejected(ReceiveDeviceMessageCommand command, RentalErrorCode code, String reason) {
        assertThatThrownBy(() -> receiveDeviceEvents.execute(command))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(code));
        assertThat(fixture.count("device_cursor")).isZero();
        assertThat(fixture.count("device_event")).isZero();
        assertThat(fixture.row("SELECT * FROM anomaly"))
                .containsEntry("anomaly_type", "BAD_SIGNATURE")
                .containsEntry("bike_no", command.getBikeNo())
                .containsEntry("status", "OPEN");
        assertThat(evidence()).containsEntry("reason", reason).containsEntry("deviceKey", command.getDeviceKey());
    }

    /** 09:00을 0으로 볼 때 {@code receivedAfter}에 받은 메시지 */
    private ReceiveDeviceMessageResult send(Duration receivedAfter, long elapsedMs, TestEvent... events) {
        clock.moveTo(START.plus(receivedAfter).toZonedDateTime());
        return receiveDeviceEvents.execute(device.eventReport(3, elapsedMs, events));
    }

    /** 단말을 다른 자전거로 옮기고, 앞 자전거에는 새 단말을 단다. */
    private void setRiding(String rentalId) {
        fixture.jdbc()
                .sql("UPDATE bike_usage SET usage_status = 'RIDING', rental_id = ? WHERE bike_no = ?")
                .params(rentalId, BIKE)
                .update();
    }

    private TestDevice moveToOtherBike() {
        applyBikeChange.execute(TestDevice.on(BIKE).asset(2));
        TestDevice moved = device.movedTo(OTHER_BIKE);
        applyBikeChange.execute(moved.asset(1));
        return moved;
    }

    /** 사건마다 '순번 이른 쪽~늦은 쪽'. 시각이 비어 있으면 '-' */
    private List<String> eventTimes() {
        return fixture.texts("""
                SELECT event_seq || ' ' || COALESCE(
                           to_char(occurred_from AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS') || '~'
                           || to_char(occurred_to AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS'), '-')
                FROM device_event ORDER BY event_seq
                """);
    }

    private void assertAnchor(String from, String to) {
        assertThat(fixture.count(
                        "device_boot_anchor WHERE boot_from = '2026-12-24T%s+09:00' AND boot_to = '2026-12-24T%s+09:00'"
                                .formatted(from, to)))
                .isOne();
    }

    private Map<String, Object> evidence() {
        return JSON.readValue(
                fixture.texts("SELECT evidence::text FROM anomaly").getFirst(), new TypeReference<>() {});
    }

    private void faultLte(long setSeq, long appliedSeq) {
        fixture.restrict(BIKE, "LTE_FAULT", null, setSeq);
        fixture.jdbc()
                .sql("INSERT INTO restriction_seq (bike_no, reason_type, last_seq) VALUES (?, 'LTE_FAULT', ?)")
                .param(BIKE)
                .param(setSeq)
                .update();
        fixture.jdbc()
                .sql("UPDATE usage_restriction SET applied_seq = ? WHERE reason_type = 'LTE_FAULT'")
                .param(appliedSeq)
                .update();
        fixture.jdbc()
                .sql("UPDATE bike_usage SET lte_fault_at = ?")
                .param(START)
                .update();
    }

    private void addTempUnlock(String unlockRequestId, String rentalId) {
        fixture.jdbc()
                .sql("""
                        INSERT INTO temp_unlock_request (unlock_request_id, rental_id, reason, issued_at)
                        VALUES (?, ?, 'KEY_LOST', ?)
                        """)
                .param(unlockRequestId)
                .param(rentalId)
                .param(START)
                .update();
    }
}
