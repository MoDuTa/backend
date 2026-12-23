package com.moduta.fieldops.infra.client;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 기사 사본 대조. */
public interface AccountHttpClient {
    @GetExchange("/internal/account/driver-versions")
    JsonNode versions(@RequestParam(required = false) @Nullable String cursor, @RequestParam int size);

    @GetExchange("/internal/account/drivers/{driverId}")
    JsonNode driver(@PathVariable String driverId);
}
