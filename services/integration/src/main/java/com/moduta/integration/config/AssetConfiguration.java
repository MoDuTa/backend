package com.moduta.integration.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.integration.application.AssetNotice.Failure;
import com.moduta.integration.infra.TenantClient;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
@ImportHttpServices(group = "bike", types = com.moduta.integration.infra.BikeImportClient.class)
class AssetConfiguration {
    @Bean
    CommonErrorCodes commonErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.INTEGRATION,
                Map.of(
                        CommonError.INTERNAL_AUTH_REQUIRED, Failure.ITG_UNAUTHENTICATED_SERVICE,
                        CommonError.CALLER_NOT_ALLOWED, Failure.ITG_CALLER_DENIED,
                        CommonError.TENANT_MISMATCH, Failure.ITG_CALLER_DENIED));
    }
}
