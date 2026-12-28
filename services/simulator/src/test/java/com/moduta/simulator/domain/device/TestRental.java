package com.moduta.simulator.domain.device;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 시험에서 지역 rental의 서명과 암호화를 맡는다. 키는 공유 샘플의 것이다. */
public final class TestRental {

    public static final String SIGN_KEY_ID = DeviceSamples.serverKeyId();
    public static final byte[] SESSION_KEY = sequence(0);
    public static final int VALID_SECONDS = 14_400;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private TestRental() {}

    public static SignedValue token(String purpose, String bikeNo, String requestId, int issueNo) {
        Map<String, Object> token = new LinkedHashMap<>();
        token.put("formatVersion", 1);
        token.put("purpose", purpose);
        token.put("bikeNo", bikeNo);
        token.put("requestId", requestId);
        token.put("issueNo", issueNo);
        token.put("serverKeyId", SIGN_KEY_ID);
        return sign(token);
    }

    /** 단말 응답을 보고 승인해 만든 허가값. 세션 키는 {@link #SESSION_KEY}다. */
    public static SignedValue permit(SignedValue deviceResponse, String rentalId, long ackSeq) {
        return sign(permitFields(deviceResponse, rentalId, ackSeq, SESSION_KEY));
    }

    /** 허가값의 항목. 시험이 일부를 바꿔 {@link #sign}으로 서명한다. */
    public static Map<String, Object> permitFields(
            SignedValue deviceResponse, String rentalId, long ackSeq, byte[] sessionKey) {
        JsonNode response = json(deviceResponse);
        String bikeNo = response.get("bikeNo").asString();
        String requestId = response.get("requestId").asString();
        String nonce = response.get("deviceNonce").asString();
        byte[] ephemeralKey =
                Base64.getDecoder().decode(response.get("ephemeralPublicKey").asString());
        Map<String, Object> permit = new LinkedHashMap<>();
        permit.put("purpose", response.get("purpose").asString());
        permit.put("bikeNo", bikeNo);
        permit.put("rentalId", rentalId);
        permit.put("requestId", requestId);
        permit.put("deviceNonce", nonce);
        permit.put(
                "sessionKeyEnc",
                Base64.getEncoder()
                        .encodeToString(HpkeBox.seal(
                                ephemeralKey,
                                utf8("MODUTA-SESSION-KEY-V1"),
                                utf8(bikeNo + "\n" + requestId + "\n" + nonce),
                                sessionKey)));
        permit.put("sessionValidSeconds", VALID_SECONDS);
        permit.put("ackSeq", ackSeq);
        permit.put("serverKeyId", SIGN_KEY_ID);
        return permit;
    }

    /** rental의 서버 서명 키로 서명한다. */
    public static SignedValue sign(Map<String, Object> fields) {
        return Ed25519Keys.sign(DeviceSamples.key("server", "privateKey"), JSON.writeValueAsBytes(fields));
    }

    public static boolean isSignedBy(byte[] publicKey, SignedValue value) {
        return Ed25519Keys.hasSigned(publicKey, value);
    }

    public static JsonNode json(SignedValue value) {
        return JSON.readTree(value.getPayload());
    }

    /** 봉인된 사건 기록을 rental의 봉인 개인키로 연다. 사건의 원문을 순서대로 돌려준다. */
    public static List<SignedValue> openRecords(@Nullable SignedValue sealedRecords, String bikeNo) {
        return JSON.readTree(openBytes(sealedRecords, bikeNo))
                .get("events")
                .valueStream()
                .map(event -> SignedValue.decode(
                        event.get("signedPayload").asString(),
                        event.get("signature").asString()))
                .toList();
    }

    public static byte[] openBytes(@Nullable SignedValue sealedRecords, String bikeNo) {
        return HpkeBox.open(
                DeviceSamples.key("seal", "privateKey"),
                utf8("MODUTA-SEALED-RECORDS-V1"),
                utf8(bikeNo),
                sealedRecords.getPayload());
    }

    /** {@code first}부터 1씩 커지는 32바이트 */
    public static byte[] sequence(int first) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (first + i);
        }
        return bytes;
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
