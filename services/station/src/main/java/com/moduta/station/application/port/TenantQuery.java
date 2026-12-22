package com.moduta.station.application.port;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 원본 조회. 응답의 data만 제공한다. */
public interface TenantQuery {
    JsonNode status(@Nullable Long reservationNo);

    JsonNode information();
}
