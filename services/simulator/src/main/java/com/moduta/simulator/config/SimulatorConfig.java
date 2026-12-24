package com.moduta.simulator.config;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.simulator.domain.SimulatorErrorCode;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PgProperties.class)
public class SimulatorConfig {

    /** API 명세서 6장. payment가 아닌 내부 호출자도 401로 답한다. */
    @Bean
    CommonErrorCodes simulatorErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.SIMULATOR,
                Map.of(
                        CommonError.INVALID_REQUEST, SimulatorErrorCode.SIM_INVALID_REQUEST,
                        CommonError.INVALID_CURSOR, SimulatorErrorCode.SIM_INVALID_REQUEST,
                        CommonError.INTERNAL_AUTH_REQUIRED, SimulatorErrorCode.SIM_INTERNAL_AUTH_REQUIRED,
                        CommonError.CALLER_NOT_ALLOWED, SimulatorErrorCode.SIM_INTERNAL_AUTH_REQUIRED));
    }
}
