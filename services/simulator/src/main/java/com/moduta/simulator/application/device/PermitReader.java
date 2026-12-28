package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.device.Ed25519Keys;
import com.moduta.simulator.domain.device.PermitPurpose;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.serverkey.ServerKeyRepository;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * rental이 서명한 허가 토큰과 허가값을 읽는다. 가상 단말이 확인하는 것은 서버 서명, 자기 식별번호, 용도와 형식뿐이고 대여 자격은 보지 않는다(R-SIM-01).
 *
 * <p>확인하지 못한 값은 모두 null이다. 까닭을 앱에 알리지 않는다.
 */
@Component
@RequiredArgsConstructor
class PermitReader {

    private static final int FORMAT_VERSION = 1;
    private static final int MAX_ID_LENGTH = 40;

    private final ServerKeyRepository serverKeys;
    private final JsonMapper json;

    @Nullable
    PermitToken readToken(VirtualDevice device, SignedValue value) {
        JsonNode node = verify(device, value);
        if (node == null) {
            return null;
        }
        try {
            return integer(node, "formatVersion", 1) == FORMAT_VERSION
                    ? new PermitToken(purpose(node), id(node, "requestId"), integer(node, "issueNo", 1))
                    : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Nullable
    Permit readPermit(VirtualDevice device, SignedValue value) {
        JsonNode node = verify(device, value);
        if (node == null) {
            return null;
        }
        try {
            String nonce = text(node, "deviceNonce");
            return Permit.builder()
                    .purpose(purpose(node))
                    .rentalId(id(node, "rentalId"))
                    .requestId(id(node, "requestId"))
                    .encodedNonce(nonce)
                    .deviceNonce(Base64.getDecoder().decode(nonce))
                    .sessionKeyEnc(Base64.getDecoder().decode(text(node, "sessionKeyEnc")))
                    .sessionValidSeconds(integer(node, "sessionValidSeconds", 1))
                    .ackSeq(number(node, "ackSeq", 0))
                    .build();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 키 ID를 알려면 서명을 확인하기 전에 JSON을 읽어야 한다. 서명이 맞기 전에는 키 ID만 쓴다. */
    private @Nullable JsonNode verify(VirtualDevice device, SignedValue value) {
        JsonNode node;
        try {
            node = json.readTree(value.getPayload());
        } catch (JacksonException e) {
            return null;
        }
        JsonNode keyId = node.path("serverKeyId");
        if (!keyId.isString()) {
            return null;
        }
        byte[] key = serverKeys.findSignKey(device.getTenantId(), keyId.stringValue());
        if (key == null || !Ed25519Keys.hasSigned(key, value)) {
            return null;
        }
        JsonNode bikeNo = node.path("bikeNo");
        return bikeNo.isString() && device.getBikeNo().equals(bikeNo.stringValue()) ? node : null;
    }

    private static PermitPurpose purpose(JsonNode node) {
        return PermitPurpose.valueOf(text(node, "purpose"));
    }

    private static String id(JsonNode node, String name) {
        String value = text(node, name);
        if (value.isBlank() || value.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(name);
        }
        return value;
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (!value.isString()) {
            throw new IllegalArgumentException(name);
        }
        return value.stringValue();
    }

    private static int integer(JsonNode node, String name, int min) {
        long value = number(node, name, min);
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(name);
        }
        return (int) value;
    }

    private static long number(JsonNode node, String name, int min) {
        JsonNode value = node.path(name);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < min) {
            throw new IllegalArgumentException(name);
        }
        return value.longValue();
    }
}
