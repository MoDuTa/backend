package com.moduta.mileage.api.publicapi.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** API-MIL-07 대여소별 마일리지 대상 조회 요청. */
public record StationTargetQueryRequest(
        @Nullable String tenantId, @Nullable List<String> stationIds) {}
