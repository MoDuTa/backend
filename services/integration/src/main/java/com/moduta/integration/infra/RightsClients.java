package com.moduta.integration.infra;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-ITG-10 권리 전송 내부 API */
public final class RightsClients {
    private RightsClients() {}

    public interface Payment {
        @PostExchange("/internal/payment/migrated-payments")
        JsonNode send(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body);

        @PostExchange("/internal/payment/migrated-payments/result-queries")
        JsonNode find(@RequestBody JsonNode body);
    }

    public interface Billing {
        @PostExchange("/internal/billing/successions")
        JsonNode send(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body);
    }

    public interface Mileage {
        @PostExchange("/internal/mileage/migrations")
        JsonNode send(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body);
    }

    public interface Rental {
        @PostExchange("/internal/rental/migrated-rentals")
        JsonNode send(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body);
    }
}
