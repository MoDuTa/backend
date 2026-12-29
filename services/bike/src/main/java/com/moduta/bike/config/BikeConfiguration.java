package com.moduta.bike.config;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.infra.client.TenantHttpClient;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** F-BIK-01·02·10 공통 오류 매핑과 Tenant 내부 호출. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = TenantHttpClient.class)
@ImportHttpServices(group = "rental-regional", types = com.moduta.bike.infra.client.RepairClient.class)
class BikeConfiguration {
    @Bean
    CommonErrorCodes bikeErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.BIKE,
                Map.of(
                        CommonError.INVALID_REQUEST, BIK_INVALID_REQUEST,
                        CommonError.INVALID_CURSOR, BIK_INVALID_CURSOR,
                        CommonError.INTERNAL_AUTH_REQUIRED, BIK_INTERNAL_AUTH_REQUIRED,
                        CommonError.CALLER_NOT_ALLOWED, BIK_ACCESS_DENIED,
                        CommonError.KEY_CONFLICT, BIK_KEY_CONFLICT,
                        CommonError.TENANT_MISMATCH, BIK_ACCESS_DENIED));
    }
}
