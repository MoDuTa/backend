package com.moduta.bike.application.port;

import tools.jackson.databind.JsonNode;

/** F-BIK-01·10 자기 지역의 최신 Tenant 원본 조회. */
public interface TenantSource {
    JsonNode status();
}
