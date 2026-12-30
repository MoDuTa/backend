package com.moduta.rental.central.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-55의 {@code queryResults}. 인수 검증 때의 권한별 조회 결과다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class HandoverQueryResultsResponse {
    private final RoleResultResponse citizen;
    private final RoleResultResponse tenantAdmin;
    private final RoleResultResponse centralAdmin;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class RoleResultResponse {
        private final int checkedCount;

        @JsonProperty("isSuccess")
        private final boolean success;
    }
}
