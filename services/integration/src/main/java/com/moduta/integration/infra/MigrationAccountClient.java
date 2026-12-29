package com.moduta.integration.infra;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.*;
import tools.jackson.databind.JsonNode;

public interface MigrationAccountClient {
    @PostExchange("/internal/account/migrations/prechecks")
    JsonNode check(@RequestBody JsonNode body);

    @PostExchange("/internal/account/migrations/members")
    JsonNode members(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body);

    @PostExchange("/internal/account/migrations/member-closures")
    JsonNode close(@RequestBody JsonNode body);

    @PostExchange("/internal/account/migrations/member-retentions")
    JsonNode retentions(@RequestBody JsonNode body);

    @GetExchange("/internal/account/migrations/member-requests")
    JsonNode requests(@RequestParam String userId);
}
