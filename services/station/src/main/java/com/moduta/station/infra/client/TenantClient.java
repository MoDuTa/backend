package com.moduta.station.infra.client;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.station.application.port.TenantQuery;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** F-STN-02·03·12 관할 지자체의 상태 및 이름 확인. */
@Component
@RequiredArgsConstructor
public class TenantClient implements TenantQuery {
    private final TenantHttpClient http;
    private final DeploymentNames names;

    @Override
    public JsonNode status(@Nullable Long reservationNo) {
        String tenantId = names.tenantId().orElseThrow().value();
        JsonNode data = call(() -> http.status(tenantId, reservationNo));
        if (!tenantId.equals(data.path("tenantId").asString(""))) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        return data;
    }

    @Override
    public JsonNode information() {
        return call(() -> http.information(names.tenantId().orElseThrow().value()));
    }

    private static JsonNode call(Supplier<@Nullable JsonNode> request) {
        try {
            JsonNode result = request.get();
            if (result != null && result.path("data").isObject()) {
                return result.path("data");
            }
        } catch (RemoteCallException | RestClientException e) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        throw new BusinessException(STN_TENANT_UNAVAILABLE);
    }
}
