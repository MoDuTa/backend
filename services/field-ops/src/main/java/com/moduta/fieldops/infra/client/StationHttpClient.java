package com.moduta.fieldops.infra.client;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-01·11 관할 기준표와 대여소 원본 조회. */
public interface StationHttpClient {
    @GetExchange("/internal/station/admin-areas")
    JsonNode areas(@RequestParam(required = false) @Nullable String cursor);

    @GetExchange("/internal/station/station-versions")
    JsonNode versions(@RequestParam(required = false) @Nullable String cursor);

    record Snapshots(List<String> stationIds) {}

    @PostExchange("/internal/station/snapshot-queries")
    JsonNode snapshots(@RequestBody Snapshots request);
}
