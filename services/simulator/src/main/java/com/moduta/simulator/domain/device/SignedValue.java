package com.moduta.simulator.domain.device;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.util.Base64;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 서명 대상 바이트와 그 서명 한 쌍(Rent API 명세서 1.3). */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class SignedValue {

    private final byte[] payload;
    private final byte[] signature;

    /**
     * 앱이 보낸 두 문자열을 푼다.
     *
     * @throws BusinessException Base64가 아닐 때
     */
    public static SignedValue decode(String signedPayload, String signature) {
        try {
            return new SignedValue(
                    Base64.getDecoder().decode(signedPayload),
                    Base64.getDecoder().decode(signature));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
    }

    public String encodedPayload() {
        return Base64.getEncoder().encodeToString(payload);
    }

    public String encodedSignature() {
        return Base64.getEncoder().encodeToString(signature);
    }
}
