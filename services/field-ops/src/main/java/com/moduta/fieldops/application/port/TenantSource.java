package com.moduta.fieldops.application.port;

import tools.jackson.databind.JsonNode;

/** F-FOP-11 지자체 상태 원본 조회(API-TNT-29). */
public interface TenantSource {
    JsonNode status(String tenantId);
}
