package com.moduta.fieldops.infra.client;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-09 지역 report 회수 필요 신고 목록 조회(API-RPT-13) HTTP 클라이언트. */
public interface ReportHttpClient {
    @GetExchange("/internal/report/recovery-targets")
    JsonNode recoveryTargets(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(required = false) @Nullable Integer size);
}
