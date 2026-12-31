package com.moduta.settlement.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.settlement.domain.SettlementErrorCode;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SettlementConfig {

    /** API 명세서 6장의 코드로 답한다. */
    @Bean
    CommonErrorCodes settlementErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.SETTLEMENT,
                Map.of(
                        CommonError.INVALID_REQUEST, SettlementErrorCode.SET_INVALID_FILTER,
                        CommonError.INVALID_CURSOR, SettlementErrorCode.SET_INVALID_CURSOR,
                        CommonError.CALLER_NOT_ALLOWED, SettlementErrorCode.SET_FORBIDDEN));
    }
}
