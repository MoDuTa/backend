package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.simulator.domain.device.DeviceEvent;
import com.moduta.simulator.domain.device.DeviceEventType;
import com.moduta.simulator.domain.device.DeviceSamples;
import com.moduta.simulator.domain.device.Ed25519Keys;
import com.moduta.simulator.domain.device.LockState;
import com.moduta.simulator.domain.device.PermitPurpose;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import com.moduta.simulator.domain.device.UnlockResult;
import com.moduta.simulator.domain.device.VirtualDevice;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/** 서명한 바이트가 rental과 함께 쓰는 샘플과 같은지 본다. Ed25519 서명은 정해진 값이라 서명까지 비교한다. */
class DeviceMessagesTest {

    private static final OffsetDateTime BOOTED_AT = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");
    private static final String BIKE_NO = "001-000123";
    private static final String RENTAL_ID = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String NONCE = "oKGio6SlpqeoqaqrrK2urw==";
    private static final String EPHEMERAL_KEY =
            Base64.getEncoder().encodeToString(DeviceSamples.key("ephemeral", "publicKey"));

    private final VirtualDevice device = device(3);

    @Test
    @DisplayName("Rent API 명세서 1.3 대여 요청의 단말 응답이 샘플과 같다")
    void rentResponse() {
        PermitToken token = new PermitToken(PermitPurpose.RENT, RENTAL_ID, 1);

        assertSame(
                "deviceResponse.RENT",
                DeviceMessages.response(token, device, NONCE, EPHEMERAL_KEY, false, List.of(), at(7_200_000)));
    }

    @Test
    @DisplayName("Rent API 명세서 1.3 상태 확인 단말 응답은 난수와 임시 공개키를 항목째 뺀다")
    void statusCheckResponse() {
        PermitToken token = new PermitToken(PermitPurpose.STATUS_CHECK, "001-0193d4e0-0a00-7e10-b203-5566778899aa", 1);

        assertSame(
                "deviceResponse.STATUS_CHECK",
                DeviceMessages.response(token, device, null, null, false, List.of(), at(7_100_000)));
    }

    @Test
    @DisplayName("Rent API 명세서 1.3 해제 실행, 해제 결과, 임시잠금 해제, 세션 종료 사건이 샘플과 같다")
    void events() {
        assertSame(
                "event.UNLOCK_EXEC",
                DeviceMessages.event(
                        42,
                        DeviceEventType.UNLOCK_EXEC,
                        RENTAL_ID,
                        RENTAL_ID,
                        3,
                        7_203_000L,
                        DeviceMessages.unlockExecContent(PermitPurpose.RENT, NONCE)));
        assertSame(
                "event.UNLOCK_RESULT",
                DeviceMessages.event(
                        43,
                        DeviceEventType.UNLOCK_RESULT,
                        RENTAL_ID,
                        RENTAL_ID,
                        3,
                        7_203_400L,
                        DeviceMessages.unlockResultContent(PermitPurpose.RENT, UnlockResult.OPEN_CONFIRMED, NONCE)));
        assertSame(
                "event.TEMP_UNLOCK",
                DeviceMessages.event(
                        44,
                        DeviceEventType.TEMP_UNLOCK,
                        RENTAL_ID,
                        null,
                        3,
                        8_400_000L,
                        DeviceMessages.tempUnlockContent(UnlockResult.OPEN_CONFIRMED)));
        assertSame("event.SESSION_END", sessionEnd());
    }

    @Test
    @DisplayName("D-SIM-28 세션 종료 증거가 샘플과 같고 발급 번호, 난수, 임시 공개키를 넣지 않는다")
    void sessionEndResponse() {
        assertSame(
                "deviceResponse.SESSION_END",
                DeviceMessages.sessionEndResponse(device, RENTAL_ID, sessionEnd(), at(9_060_000)));
    }

    @Test
    @DisplayName("D-SIM-28 미실행 증명이 샘플과 같고 받은 허가값의 서명을 담는다")
    void notExecutedProof() {
        SignedValue received = DeviceSamples.signed("permit.RENT");
        Permit permit = Permit.builder()
                .purpose(PermitPurpose.RENT)
                .requestId(RENTAL_ID)
                .encodedNonce(NONCE)
                .build();

        assertSame(
                "notExecutedProof",
                DeviceMessages.notExecutedProof(device, permit, received.encodedSignature(), at(7_212_000)));
    }

    @Test
    @DisplayName("API-RNT-11 메시지 서명 대상이 샘플과 같다")
    void eventReport() {
        assertSame(
                "eventReport",
                DeviceMessages.eventReport(
                        device,
                        List.of(stored(42, "event.UNLOCK_EXEC"), stored(43, "event.UNLOCK_RESULT")),
                        at(7_203_600)));
    }

    @Test
    @DisplayName("Rent API 명세서 1.3 봉인할 묶음은 샘플을 연 값과 바이트까지 같다")
    void sealedRecords() {
        SignedValue sample = DeviceSamples.signed("sealedRecords");
        List<DeviceEvent> events = TestRental.openRecords(sample, BIKE_NO).stream()
                .map(signed -> stored(41, signed))
                .toList();

        assertThat(events).isNotEmpty();
        assertThat(DeviceMessages.bytes(DeviceMessages.sealedRecords(events)))
                .isEqualTo(TestRental.openBytes(sample, BIKE_NO));
    }

    private static ObjectNode sessionEnd() {
        return DeviceMessages.event(
                46, DeviceEventType.SESSION_END, RENTAL_ID, null, 3, 9_060_000L, DeviceMessages.sessionEndContent());
    }

    private static void assertSame(String sample, ObjectNode actual) {
        SignedValue expected = DeviceSamples.signed(sample);
        SignedValue signed = Ed25519Keys.sign(DeviceSamples.key("device", "privateKey"), DeviceMessages.bytes(actual));
        assertThat(new String(signed.getPayload(), StandardCharsets.UTF_8))
                .isEqualTo(new String(expected.getPayload(), StandardCharsets.UTF_8));
        assertThat(signed.encodedSignature()).isEqualTo(expected.encodedSignature());
    }

    private static DeviceEvent stored(long eventSeq, String sample) {
        return stored(eventSeq, DeviceSamples.signed(sample));
    }

    private static DeviceEvent stored(long eventSeq, SignedValue signed) {
        return DeviceEvent.builder().eventSeq(eventSeq).signed(signed).build();
    }

    private static VirtualDevice device(long bootNo) {
        return VirtualDevice.builder()
                .bikeNo(BIKE_NO)
                .tenantId("001")
                .lockState(LockState.LOCKED)
                .bootNo(bootNo)
                .bootedAt(BOOTED_AT)
                .build();
    }

    private static OffsetDateTime at(long elapsedMs) {
        return BOOTED_AT.plus(Duration.ofMillis(elapsedMs));
    }
}
