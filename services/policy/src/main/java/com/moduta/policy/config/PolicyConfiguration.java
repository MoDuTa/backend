package com.moduta.policy.config;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.springframework.context.annotation.*;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration
@ImportHttpServices(group = "tenant", types = com.moduta.policy.infra.client.TenantClient.class)
class PolicyConfiguration {
    @Bean
    CommonErrorCodes commonErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.POLICY,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        POL_INVALID_INPUT,
                        CommonError.INVALID_CURSOR,
                        POL_INVALID_INPUT,
                        CommonError.KEY_CONFLICT,
                        POL_KEY_CONFLICT,
                        CommonError.CALLER_NOT_ALLOWED,
                        POL_FORBIDDEN,
                        CommonError.SERVICE_UNAVAILABLE,
                        POL_TEMPORARY_UNAVAILABLE));
    }
}
