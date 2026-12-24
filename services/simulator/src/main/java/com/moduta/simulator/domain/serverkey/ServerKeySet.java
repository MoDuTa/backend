package com.moduta.simulator.domain.serverkey;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.KeyText;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 지자체 하나의 단말 공통 설정. 지역 rental의 서명 공개키 목록과 봉인 공개키다(D-SIM-29). */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServerKeySet {

    /** Rent D-RNT-174 */
    private static final Pattern SIGN_KEY_ID =
            Pattern.compile("rnt-([0-9]{3})-sign-[0-9]{4}(?:0[1-9]|1[0-2])-v[1-9][0-9]*");

    private static final int MAX_ID_LENGTH = 40;

    private final String tenantId;
    /** 키 ID별 서명 공개키 */
    private final Map<String, byte[]> signKeys;

    private final byte[] sealKey;

    /**
     * 받은 값을 확인한다. 하나라도 틀리면 전체를 거절한다(D-SIM-32).
     *
     * @param signKeys 키 ID별 서명 공개키(Base64)
     * @param sealKey 봉인 공개키(Base64)
     */
    public static ServerKeySet of(String tenantId, Map<String, String> signKeys, String sealKey) {
        Map<String, byte[]> decoded = new TreeMap<>();
        signKeys.forEach((id, key) -> {
            Matcher matcher = SIGN_KEY_ID.matcher(id);
            if (id.length() > MAX_ID_LENGTH
                    || !matcher.matches()
                    || !matcher.group(1).equals(tenantId)) {
                throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
            }
            decoded.put(id, decode(key));
        });
        return new ServerKeySet(tenantId, decoded, decode(sealKey));
    }

    private static byte[] decode(String encoded) {
        byte @Nullable [] key = KeyText.decode(encoded);
        if (key == null) {
            throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
        }
        return key;
    }
}
