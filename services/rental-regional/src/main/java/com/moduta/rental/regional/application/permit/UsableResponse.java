package com.moduta.rental.regional.application.permit;

import com.moduta.rental.regional.domain.device.DeviceResponse;
import com.moduta.rental.regional.domain.permit.HpkeBox;
import com.moduta.rental.regional.domain.permit.PermitPurpose;
import com.moduta.rental.regional.domain.permit.PermitToken;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** 허가값을 만들 수 있는 단말 응답(F-RNT-01 5단계·E9, F-RNT-04 A1-3·E6). */
public final class UsableResponse {

    private static final int MIN_NONCE_BYTES = 16;
    private static final int MAX_NONCE_BYTES = 64;

    private final int issueNo;
    private final String deviceNonce;
    private final byte[] ephemeralPublicKey;

    private UsableResponse(int issueNo, String deviceNonce, byte[] ephemeralPublicKey) {
        this.issueNo = issueNo;
        this.deviceNonce = deviceNonce;
        this.ephemeralPublicKey = ephemeralPublicKey;
    }

    /**
     * 번호가 맞고 단말 난수와 쓸 수 있는 임시 공개키가 있으면 돌려준다.
     *
     * @param issued 이 요청으로 발급한 토큰
     */
    public static Optional<UsableResponse> of(
            DeviceResponse response, PermitPurpose purpose, String requestId, List<PermitToken> issued) {
        Integer issueNo = response.issueNo();
        String nonce = response.deviceNonce();
        byte[] key = decode(response.ephemeralPublicKey());
        byte[] nonceBytes = decode(nonce);
        if (!isAnswerTo(response, purpose, requestId, issued)
                || issueNo == null
                || nonce == null
                || key == null
                || nonceBytes == null
                || nonceBytes.length < MIN_NONCE_BYTES
                || nonceBytes.length > MAX_NONCE_BYTES
                || !canSeal(key, response.bikeNo(), requestId, nonce)) {
            return Optional.empty();
        }
        return Optional.of(new UsableResponse(issueNo, nonce, key));
    }

    /** 이 요청으로 발급한 토큰에 답한 것인지 */
    public static boolean isAnswerTo(
            DeviceResponse response, PermitPurpose purpose, String requestId, List<PermitToken> issued) {
        Integer issueNo = response.issueNo();
        return response.purpose().name().equals(purpose.name())
                && response.requestId().equals(requestId)
                && issued.stream()
                        .anyMatch(token -> token.purpose() == purpose
                                && token.bikeNo().equals(response.bikeNo())
                                && issueNo != null
                                && token.issueNo() == issueNo);
    }

    public int issueNo() {
        return issueNo;
    }

    public String deviceNonce() {
        return deviceNonce;
    }

    public byte[] ephemeralPublicKey() {
        return ephemeralPublicKey.clone();
    }

    /** 자전거를 선점하기 전에 실제로 암호화해 본다. 선점한 뒤에 못 쓰는 키로 드러나면 자전거가 잡힌 채 남는다. */
    private static boolean canSeal(byte[] key, String bikeNo, String requestId, String nonce) {
        return HpkeBox.sealSessionKey(key, bikeNo, requestId, nonce, new byte[32]) != null;
    }

    private static byte @Nullable [] decode(@Nullable String text) {
        if (text == null) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
