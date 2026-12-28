package com.moduta.policy.domain;

import java.util.regex.Pattern;

/** API 1.2 지자체 정책 버전·예약 식별자 */
public final class PolicyIds {
    private static final Pattern UUID_V7 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private PolicyIds() {}

    public static boolean isValid(String id) {
        return UUID_V7.matcher(id).matches();
    }

    public static void requireValid(String id) {
        if (!isValid(id)) throw PolicyError.POL_INVALID_INPUT.failure();
    }
}
