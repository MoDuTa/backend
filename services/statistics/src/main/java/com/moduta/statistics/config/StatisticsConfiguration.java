package com.moduta.statistics.config;

import static com.moduta.statistics.domain.StatisticsErrorCode.STT_FORBIDDEN;
import static com.moduta.statistics.domain.StatisticsErrorCode.STT_INVALID_INPUT;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.statistics.domain.usage.AnonKeyHasher;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;

/** statistics 서비스 공통 오류 매핑, 익명 키 해시 생성기 및 엄격 역직렬화 설정. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StatisticsProperties.class)
public class StatisticsConfiguration {

    @Bean
    CommonErrorCodes statisticsErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.STATISTICS,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        STT_INVALID_INPUT,
                        CommonError.INVALID_CURSOR,
                        STT_INVALID_INPUT,
                        CommonError.CALLER_NOT_ALLOWED,
                        STT_FORBIDDEN));
    }

    @Bean
    AnonKeyHasher anonKeyHasher(StatisticsProperties properties) {
        return new AnonKeyHasher(properties.anonKeySalt());
    }

    @Bean
    JsonMapperBuilderCustomizer statisticsStrictStrings() {
        return builder -> builder.withCoercionConfig(
                String.class,
                c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
