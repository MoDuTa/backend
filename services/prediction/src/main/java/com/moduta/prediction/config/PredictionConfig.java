package com.moduta.prediction.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.prediction.domain.PredictionErrorCode;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class PredictionConfig {

    /** API 명세서 6장의 코드로 답한다. 내부 인증 실패도 403이다(API-PRD-07). */
    @Bean
    CommonErrorCodes predictionErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.PREDICTION,
                Map.of(
                        CommonError.INVALID_REQUEST, PredictionErrorCode.PRD_INVALID_INPUT,
                        CommonError.INVALID_CURSOR, PredictionErrorCode.PRD_INVALID_INPUT,
                        CommonError.INTERNAL_AUTH_REQUIRED, PredictionErrorCode.PRD_FORBIDDEN,
                        CommonError.CALLER_NOT_ALLOWED, PredictionErrorCode.PRD_FORBIDDEN,
                        CommonError.TENANT_MISMATCH, PredictionErrorCode.PRD_TENANT_MISMATCH,
                        CommonError.SERVICE_UNAVAILABLE, PredictionErrorCode.PRD_SERVICE_UNAVAILABLE));
    }
}
