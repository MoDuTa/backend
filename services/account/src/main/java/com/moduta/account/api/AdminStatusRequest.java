package com.moduta.account.api;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-ACC-13 관리자 계정 변경. 숫자 문자열·실수를 상태 버전으로 변환하지 않는다. */
public record AdminStatusRequest(@Nullable JsonNode expectedStateVersion) {
    public long version() {
        if (expectedStateVersion == null
                || !expectedStateVersion.isIntegralNumber()
                || !expectedStateVersion.canConvertToLong()) {
            throw ACC_INVALID_REQUEST.failure();
        }
        return expectedStateVersion.longValue();
    }
}
