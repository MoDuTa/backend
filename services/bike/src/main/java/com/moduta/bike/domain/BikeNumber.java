package com.moduta.bike.domain;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.common.core.error.BusinessException;
import java.util.regex.Pattern;

/** F-BIK-01·02 자전거 번호와 등록 요청 번호 형식. */
public final class BikeNumber {
    private static final Pattern UUID7 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{3}-(?!000000)[0-9]{6}");

    private BikeNumber() {}

    public static boolean isRequestKey(String key) {
        return UUID7.matcher(key).matches();
    }

    public static void requireRequestKey(String key) {
        if (!isRequestKey(key)) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    public static void requireRef(String ref, String tenant) {
        if (UUID7.matcher(ref).matches()) return;
        if (!NUMBER.matcher(ref).matches()) throw new BusinessException(BIK_INVALID_REQUEST);
        if (!ref.startsWith(tenant + "-")) throw new BusinessException(BIK_NOT_FOUND);
    }

    public static void requireNumber(String value) {
        if (!NUMBER.matcher(value).matches()) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    public static boolean isLocalNumber(String value, String tenant) {
        return NUMBER.matcher(value).matches() && value.startsWith(tenant + "-");
    }
}
