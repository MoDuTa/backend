package com.moduta.bike.infra.client;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-BIK-04 자전거 정비 처리. */
public interface RepairClient extends com.moduta.bike.application.port.CompleteRepair {
    @Override
    @PostExchange("/internal/rental/bikes/{bikeNo}/repair-completions")
    JsonNode complete(
            @PathVariable String bikeNo, @RequestHeader("Idempotency-Key") String key, @RequestBody Body body);
}
