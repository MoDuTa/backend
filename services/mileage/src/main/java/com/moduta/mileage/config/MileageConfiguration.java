package com.moduta.mileage.config;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.mileage.infra.client.payment.PaymentClient;
import com.moduta.mileage.infra.client.rental.RegionalRentalClient;
import com.moduta.mileage.infra.client.tenant.TenantClient;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

/** mileage 서비스 공통 오류 매핑, HTTP 클라이언트 및 JSON 엄격 역직렬화 설정. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "tenant", types = TenantClient.class)
@ImportHttpServices(group = "payment", types = PaymentClient.class)
@ImportHttpServices(group = "rental-regional", types = RegionalRentalClient.class)
public class MileageConfiguration {

    @Bean
    CommonErrorCodes mileageErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.MILEAGE,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        MIL_INVALID_REQUEST,
                        CommonError.INVALID_CURSOR,
                        MIL_INVALID_REQUEST,
                        CommonError.CALLER_NOT_ALLOWED,
                        MIL_FORBIDDEN));
    }

    @Bean
    JsonMapperBuilderCustomizer mileageStrictStrings() {
        return builder -> builder.withCoercionConfig(
                String.class,
                c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
