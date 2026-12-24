package com.moduta.simulator.domain.copy;

import com.moduta.simulator.domain.device.KeyFingerprint;
import com.moduta.simulator.domain.device.KeyText;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * bike가 알려 준 자전거의 지금 값(EV-BIK-01, API-BIK-17).
 *
 * @param keyFingerprint 현재 단말 공개키의 지문. 등록된 단말이 없으면 null
 */
public record BikeSnapshot(
        String bikeNo, String tenantId, @Nullable String keyFingerprint, long version) {

    private static final Pattern BIKE_NO = Pattern.compile("[0-9]{3}-[0-9]{6}");

    /**
     * 받은 값으로 만든다.
     *
     * @param currentPublicKey 현재 단말 공개키(Base64). 등록된 단말이 없으면 null
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static BikeSnapshot of(
            @Nullable String bikeNo, @Nullable String tenantId, @Nullable String currentPublicKey, long version) {
        if (bikeNo == null
                || tenantId == null
                || !BIKE_NO.matcher(bikeNo).matches()
                || !bikeNo.startsWith(tenantId + "-")
                || version < 1) {
            throw new IllegalArgumentException("자전거 자산의 번호, 소속, 버전이 맞지 않습니다: " + bikeNo);
        }
        if (currentPublicKey == null) {
            return new BikeSnapshot(bikeNo, tenantId, null, version);
        }
        byte @Nullable [] key = KeyText.decode(currentPublicKey);
        if (key == null) {
            throw new IllegalArgumentException("자전거 자산의 단말 공개키 형식이 틀립니다: " + bikeNo);
        }
        return new BikeSnapshot(bikeNo, tenantId, KeyFingerprint.of(key), version);
    }
}
