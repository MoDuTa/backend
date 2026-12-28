package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand.SignedEvent;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/** 시험용 단말. 새로 만든 키로 API 명세서 1.3의 값에 서명한다. */
record TestDevice(String bikeNo, String publicKey, PrivateKey privateKey) {

    private static final JsonMapper JSON = new JsonMapper();

    static TestDevice on(String bikeNo) {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            byte[] encoded = pair.getPublic().getEncoded();
            String publicKey = Base64.getEncoder()
                    .encodeToString(Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length));
            return new TestDevice(bikeNo, publicKey, pair.getPrivate());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 다른 자전거로 옮겨 단 같은 단말 */
    TestDevice movedTo(String newBikeNo) {
        return new TestDevice(newBikeNo, publicKey, privateKey);
    }

    /** 이 단말을 현재 키로 등록한 운영 중 자전거 */
    BikeSnapshot asset(long version) {
        return BikeSnapshot.of("001", bikeNo, version, "ACTIVE", publicKey, null, null, List.of());
    }

    /** 이 단말이 현재 키이고 {@code previous}를 만료 시각까지 함께 받는 자전거 */
    BikeSnapshot assetReplacing(TestDevice previous, OffsetDateTime expiresAt, long version) {
        return BikeSnapshot.of("001", bikeNo, version, "ACTIVE", publicKey, previous.publicKey, expiresAt, List.of());
    }

    /** API-RNT-11 사건 메시지. {@code events}의 순서대로 순번을 적는다. */
    ReceiveDeviceMessageCommand eventReport(long bootNo, long elapsedMs, TestEvent... events) {
        return message(reportBody(bootNo, elapsedMs, events), events);
    }

    Map<String, Object> reportBody(long bootNo, long elapsedMs, TestEvent... events) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("bikeNo", bikeNo);
        body.put("bootNo", bootNo);
        body.put("elapsedMs", elapsedMs);
        body.put("eventSeqs", Arrays.stream(events).map(TestEvent::eventSeq).toList());
        return body;
    }

    /** API-RNT-12 상태 보고를 푼 값. 시험마다 필요한 항목만 바꿔 쓴다. */
    Map<String, Object> statusBody(long bootNo, long elapsedMs, String lockState, TestEvent... events) {
        Map<String, Object> body = reportBody(bootNo, elapsedMs, events);
        body.put("lockState", lockState);
        body.put("hasSession", false);
        body.put("batteryPercent", 80);
        body.put("gps", List.of());
        body.put("unlockRecords", List.of());
        body.put("beacon", null);
        body.put("otherBeacon", null);
        return body;
    }

    ReceiveDeviceMessageCommand message(Map<String, Object> body, TestEvent... events) {
        SignedEvent signed = sign(JSON.writeValueAsString(body));
        return ReceiveDeviceMessageCommand.builder()
                .bikeNo(bikeNo)
                .deviceKey(publicKey)
                .signedPayload(signed.getSignedPayload())
                .signature(signed.getSignature())
                .events(Arrays.stream(events).map(this::sign).toList())
                .build();
    }

    /** {@code signer}가 서명한 사건. 서명이 틀린 사건은 다른 단말로 서명해 만든다. */
    private SignedEvent sign(TestEvent event) {
        TestDevice signer = event.signer() == null ? this : event.signer();
        return signer.sign(JSON.writeValueAsString(event.body()));
    }

    SignedEvent sign(String payload) {
        try {
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(bytes);
            return SignedEvent.builder()
                    .signedPayload(Base64.getEncoder().encodeToString(bytes))
                    .signature(Base64.getEncoder().encodeToString(signer.sign()))
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 단말 사건 하나. {@code signer}가 null이면 메시지를 보낸 단말이 서명한다. */
    record TestEvent(
            long eventSeq,
            Map<String, Object> body,
            @Nullable TestDevice signer) {

        private static final String DEVICE_NONCE = "oKGio6SlpqeoqaqrrK2urw==";

        /** 종류에 맞는 내용(API 명세서 1.3)을 담은 사건 */
        static TestEvent of(
                long eventSeq,
                String eventType,
                @Nullable String rentalId,
                @Nullable String requestId,
                long bootNo,
                long elapsedMs) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("eventSeq", eventSeq);
            body.put("eventType", eventType);
            body.put("rentalId", rentalId);
            body.put("requestId", requestId);
            body.put("bootNo", bootNo);
            body.put("elapsedMs", elapsedMs);
            body.put("content", content(eventType));
            return new TestEvent(eventSeq, body, null);
        }

        /** 대여 없이 잠근 잠금 결과. 판정 없이 기록만 한다. */
        static TestEvent lockWithoutRental(long eventSeq, long bootNo, long elapsedMs) {
            return of(eventSeq, "LOCK_RESULT", null, null, bootNo, elapsedMs);
        }

        private static Map<String, Object> content(String eventType) {
            Map<String, Object> content = new LinkedHashMap<>();
            switch (eventType) {
                case "UNLOCK_EXEC" -> {
                    content.put("purpose", "RENT");
                    content.put("deviceNonce", DEVICE_NONCE);
                }
                case "UNLOCK_RESULT" -> {
                    content.put("purpose", "RENT");
                    content.put("result", "OPEN_CONFIRMED");
                    content.put("deviceNonce", DEVICE_NONCE);
                }
                case "TEMP_UNLOCK" -> content.put("result", "OPEN_CONFIRMED");
                case "LOCK_RESULT" -> {
                    content.put("isLeverLocked", true);
                    content.put("isSessionDiscarded", false);
                    content.put("beacon", Map.of("tenantId", "001", "beaconId", "001-B017", "rssi", -55));
                    content.put("otherBeacon", null);
                    content.put(
                            "gps", List.of(Map.of("latitude", 37.5665, "longitude", 126.978, "horizontalErrorM", 8.5)));
                }
                case "SESSION_END" -> content.put("reason", "APP_REQUEST");
                default -> throw new IllegalArgumentException(eventType);
            }
            return content;
        }

        TestEvent signedBy(TestDevice other) {
            return new TestEvent(eventSeq, body, other);
        }

        TestEvent with(String name, @Nullable Object value) {
            Map<String, Object> changed = new LinkedHashMap<>(body);
            changed.put(name, value);
            return new TestEvent(eventSeq, changed, signer);
        }

        TestEvent without(String name) {
            Map<String, Object> changed = new LinkedHashMap<>(body);
            changed.remove(name);
            return new TestEvent(eventSeq, changed, signer);
        }

        TestEvent withContent(String name, @Nullable Object value) {
            Map<String, Object> changed = new LinkedHashMap<>(content());
            changed.put(name, value);
            return with("content", changed);
        }

        TestEvent withoutContent(String name) {
            Map<String, Object> changed = new LinkedHashMap<>(content());
            changed.remove(name);
            return with("content", changed);
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> content() {
            return (Map<String, Object>) body.get("content");
        }
    }
}
