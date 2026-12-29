package com.moduta.bike.infra.client;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

public interface RepairClient {
    record Body(String repairNo, long bikeVersion) {}

    @PostExchange("/internal/rental/bikes/{bikeNo}/repair-completions")
    JsonNode complete(
            @PathVariable String bikeNo, @RequestHeader("Idempotency-Key") String key, @RequestBody Body body);
}
