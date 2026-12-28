package com.moduta.report.config;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_FORBIDDEN;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REGION_MISMATCH;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.report.infra.client.rental.RentalClient;
import com.moduta.report.infra.client.tenant.TenantClient;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

/** report 서비스 공통 오류 매핑 및 내부 HTTP 클라이언트 설정. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "rental-regional", types = RentalClient.class)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
public class ReportConfiguration {

    @Bean
    CommonErrorCodes reportErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.REPORT,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        RPT_INVALID_INPUT,
                        CommonError.INVALID_CURSOR,
                        RPT_INVALID_INPUT,
                        CommonError.TENANT_MISMATCH,
                        RPT_REGION_MISMATCH,
                        CommonError.CALLER_NOT_ALLOWED,
                        RPT_FORBIDDEN));
    }

    @Bean
    JsonMapperBuilderCustomizer reportStrictStrings() {
        return builder -> builder.withCoercionConfig(
                String.class,
                c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
