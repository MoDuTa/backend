package com.moduta.fieldops.infra.client;

import com.moduta.fieldops.application.port.TenantSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 API-TNT-29 지자체 최신 상태 조회 구현. */
@Component
@RequiredArgsConstructor
class HttpTenantSource implements TenantSource {
    private final TenantHttpClient client;

    @Override
    public JsonNode status(String tenantId) {
        JsonNode response = client.status(tenantId);
        if (response == null || !response.path("data").isObject()) {
            throw new IllegalArgumentException("지자체 상태 응답 오류");
        }
        return response.path("data");
    }
}
