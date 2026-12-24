package com.moduta.billing.config;

import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class BillingConfig {

    /** API 명세서 6장의 코드로 답한다. */
    @Bean
    CommonErrorCodes billingErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.BILLING,
                Map.of(
                        CommonError.INVALID_REQUEST, BillingErrorCode.BIL_INVALID_INPUT,
                        CommonError.TENANT_MISMATCH, BillingErrorCode.BIL_FORBIDDEN,
                        CommonError.CALLER_NOT_ALLOWED, BillingErrorCode.BIL_INTERNAL_FORBIDDEN,
                        CommonError.KEY_CONFLICT, BillingErrorCode.BIL_KEY_CONFLICT));
    }
}
