package com.moduta.mileage.api.internal.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** API-MIL-14 이관 저장 결과 조회 요청. */
public record QueryMigrationResultsRequest(
        @Nullable String tenantId,
        @Nullable String requestType,
        @Nullable List<String> requestIds) {}
