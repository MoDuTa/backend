package com.moduta.rental.central.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.rental.central.domain.RentalErrorCode;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RentalConfig {

    /** API 명세서 6장의 안내 문구로 답한다. */
    @Bean
    CommonErrorCodes rentalErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.RENTAL_CENTRAL,
                Map.of(
                        CommonError.INVALID_REQUEST, RentalErrorCode.RNT_INVALID_REQUEST,
                        CommonError.INVALID_CURSOR, RentalErrorCode.RNT_INVALID_REQUEST,
                        CommonError.CALLER_NOT_ALLOWED, RentalErrorCode.RNT_ACCESS_DENIED,
                        CommonError.TENANT_MISMATCH, RentalErrorCode.RNT_TENANT_MISMATCH));
    }
}
