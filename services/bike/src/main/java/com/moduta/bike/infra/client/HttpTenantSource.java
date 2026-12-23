package com.moduta.bike.infra.client;

import static com.moduta.bike.domain.BikeError.BIK_ACCESS_DENIED;
import static com.moduta.bike.domain.BikeError.BIK_REGISTRATION_BLOCKED;
import static com.moduta.bike.domain.BikeError.BIK_TENANT_UNAVAILABLE;

import com.moduta.bike.application.port.TenantSource;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.RemoteCallException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** F-BIK-01·10 원본을 한 번 확인하고 통신 오류를 다시 시도 가능한 업무 오류로 변환한다. */
@Component
@RequiredArgsConstructor
class HttpTenantSource implements TenantSource {
    private final TenantHttpClient client;
    private final DeploymentNames deployment;

    @Override
    public JsonNode status() {
        try {
            String region = deployment.tenantId().orElseThrow().value();
            JsonNode response = client.status(region);
            if (response != null && response.path("data").isObject()) return response.path("data");
        } catch (RemoteCallException e) {
            if (Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("TNT_TENANT_NOT_FOUND"))
                throw new BusinessException(BIK_REGISTRATION_BLOCKED);
            if (Integer.valueOf(403).equals(e.getStatus()) && e.hasCode("TNT_TENANT_SCOPE_DENIED"))
                throw new BusinessException(BIK_ACCESS_DENIED);
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        } catch (RestClientException e) {
            throw new BusinessException(BIK_TENANT_UNAVAILABLE);
        }
        throw new BusinessException(BIK_TENANT_UNAVAILABLE);
    }
}
