package com.moduta.fieldops.config;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_ACCESS_DENIED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INTERNAL_AUTH_REQUIRED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_TENANT_MISMATCH;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.fieldops.infra.client.*;
import com.moduta.fieldops.infra.solver.RouteSolverProperties;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

/** F-FOP-01·02·05·06·07·11·13 지역 내부 호출과 공통 오류 매핑. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RouteSolverProperties.class)
@ImportHttpServices(group = "station", types = StationHttpClient.class)
@ImportHttpServices(group = "bike", types = BikeHttpClient.class)
@ImportHttpServices(group = "account", types = AccountHttpClient.class)
@ImportHttpServices(group = "tenant", types = TenantHttpClient.class)
@ImportHttpServices(group = "rental-regional", types = RentalHttpClient.class)
@ImportHttpServices(group = "report", types = ReportHttpClient.class)
@ImportHttpServices(group = "prediction", types = PredictionHttpClient.class)
class FieldOpsConfiguration {
    @Bean
    CommonErrorCodes fieldOpsCodes() {
        return CommonErrorCodes.of(
                ServiceModule.FIELD_OPS,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        FOP_INVALID_INPUT,
                        CommonError.INVALID_CURSOR,
                        FOP_INVALID_INPUT,
                        CommonError.INTERNAL_AUTH_REQUIRED,
                        FOP_INTERNAL_AUTH_REQUIRED,
                        CommonError.TENANT_MISMATCH,
                        FOP_TENANT_MISMATCH,
                        CommonError.CALLER_NOT_ALLOWED,
                        FOP_ACCESS_DENIED));
    }

    @Bean
    JsonMapperBuilderCustomizer fieldOpsCodesAsStrings() {
        return builder -> builder.withCoercionConfig(
                String.class,
                c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
