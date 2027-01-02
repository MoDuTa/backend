package com.moduta.fieldops.infra.client;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-09 지역 prediction 계획 최신 상태 조회(API-PRD-07) HTTP 클라이언트. */
public interface PredictionHttpClient {
    @GetExchange("/internal/prediction/centers/{centerId}/plan-state")
    JsonNode planState(@PathVariable String centerId);
}
