package com.moduta.fieldops.infra.client;

import java.util.List;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 정비센터 사본 대조. */
public interface BikeHttpClient {
    @GetExchange("/internal/bike/maintenance-centers/versions")
    JsonNode versions();

    @GetExchange("/internal/bike/maintenance-centers/snapshots")
    JsonNode snapshots(@RequestParam List<String> centerIds);
}
