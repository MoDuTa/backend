package com.moduta.station.config;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.station.infra.client.TenantHttpClient;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ImportHttpServices(group = "tenant", types = TenantHttpClient.class)
public class StationConfiguration {
    /** API-STN-06·07 이름·행정구역 코드 등 문자열 필드의 숫자·불리언 자동 변환을 막는다. */
    @Bean
    JsonMapperBuilderCustomizer stationStringInput() {
        return builder -> builder.withCoercionConfig(
                String.class,
                config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }

    @Bean
    CommonErrorCodes stationErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.STATION,
                Map.of(
                        CommonError.INVALID_REQUEST, STN_INVALID_INPUT,
                        CommonError.INVALID_CURSOR, STN_INVALID_INPUT,
                        CommonError.TENANT_MISMATCH, STN_REGION_MISMATCH,
                        CommonError.CALLER_NOT_ALLOWED, STN_FORBIDDEN,
                        CommonError.KEY_CONFLICT, STN_KEY_CONFLICT));
    }
}
