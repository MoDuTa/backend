package com.moduta.payment.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.payment.domain.PaymentErrorCode;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

@Configuration(proxyBeanMethods = false)
public class PaymentConfig {

    /** API 명세서 6장의 코드로 답한다. */
    @Bean
    CommonErrorCodes paymentErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.PAYMENT,
                Map.of(
                        CommonError.INVALID_REQUEST, PaymentErrorCode.PAY_INVALID_INPUT,
                        CommonError.INVALID_CURSOR, PaymentErrorCode.PAY_CURSOR_INVALID,
                        CommonError.CALLER_NOT_ALLOWED, PaymentErrorCode.PAY_INTERNAL_FORBIDDEN,
                        CommonError.TENANT_MISMATCH, PaymentErrorCode.PAY_TENANT_MISMATCH));
    }

    /** 번호 자리에 숫자나 참·거짓이 오면 문자열로 바꿔 받지 않고 거절한다. */
    @Bean
    JsonMapperBuilderCustomizer strictStrings() {
        return builder -> builder.withCoercionConfig(
                String.class,
                config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
