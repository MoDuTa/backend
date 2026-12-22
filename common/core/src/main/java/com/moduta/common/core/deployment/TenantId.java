package com.moduta.common.core.deployment;

import java.util.regex.Pattern;

/** 지자체 번호. 숫자 세 자리다. */
public record TenantId(String value) {

    private static final Pattern FORMAT = Pattern.compile("[0-9]{3}");

    public TenantId {
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("지자체 번호는 숫자 세 자리여야 합니다: " + value);
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
