package com.moduta.integration.infra;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.*;
import tools.jackson.databind.JsonNode;

public interface StationAssetGateway {
    @PostExchange("/internal/station/import-jobs/{jobId}/{operation}")
    JsonNode send(
            @PathVariable String jobId,
            @PathVariable String operation,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody JsonNode body);

    @GetExchange("/internal/station/import-jobs/{jobId}/results")
    JsonNode results(
            @PathVariable String jobId,
            @RequestParam String stage,
            @RequestParam(required = false) @Nullable String cursor);
}
