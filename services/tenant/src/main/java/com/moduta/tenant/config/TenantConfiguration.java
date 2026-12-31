package com.moduta.tenant.config;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.error.*;
import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.springframework.context.annotation.*;

@org.springframework.web.service.registry.ImportHttpServices(
        group = "account",
        types = com.moduta.tenant.infra.client.MasterClient.class)
@org.springframework.web.service.registry.ImportHttpServices(
        group = "account--drivers",
        types = com.moduta.tenant.infra.client.ReadinessClients.Drivers.class)
@org.springframework.web.service.registry.ImportHttpServices(
        group = "policy",
        types = com.moduta.tenant.infra.client.ReadinessClients.Policy.class)
@org.springframework.web.service.registry.ImportHttpServices(
        group = "station",
        types = com.moduta.tenant.infra.client.ReadinessClients.Station.class)
@org.springframework.web.service.registry.ImportHttpServices(
        group = "integration",
        types = com.moduta.tenant.infra.client.ReadinessClients.Integration.class)
@org.springframework.web.service.registry.ImportHttpServices(
        group = "rental-central",
        types = com.moduta.tenant.infra.client.RentalHandoverClient.class)
@Configuration
class TenantConfiguration {
    @Bean
    CommonErrorCodes commonErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.TENANT,
                Map.of(
                        CommonError.KEY_CONFLICT,
                        TNT_IDEMPOTENCY_KEY_CONFLICT,
                        CommonError.INVALID_REQUEST,
                        TNT_INVALID_INPUT,
                        CommonError.INVALID_CURSOR,
                        TNT_INVALID_INPUT,
                        CommonError.INTERNAL_AUTH_REQUIRED,
                        TNT_CALLER_DENIED,
                        CommonError.CALLER_NOT_ALLOWED,
                        TNT_CALLER_DENIED,
                        CommonError.TENANT_MISMATCH,
                        TNT_TENANT_SCOPE_DENIED,
                        CommonError.SERVICE_UNAVAILABLE,
                        TNT_SOURCE_UNAVAILABLE));
    }
}
