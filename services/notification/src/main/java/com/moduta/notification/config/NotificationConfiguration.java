package com.moduta.notification.config;

import com.moduta.common.core.error.*;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.notification.domain.NotificationError;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.*;
import tools.jackson.databind.cfg.*;

/** F-NTF-01 알림 수신 설정, F-NTF-03 알림 저장 및 전송 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WebConnectionProperties.class)
public class NotificationConfiguration {
    @Bean
    CommonErrorCodes notificationErrorCodes() {
        return CommonErrorCodes.of(
                ServiceModule.NOTIFICATION,
                Map.of(
                        CommonError.INVALID_REQUEST,
                        NotificationError.NTF_INVALID_REQUEST,
                        CommonError.KEY_CONFLICT,
                        NotificationError.NTF_IDEMPOTENCY_KEY_CONFLICT));
    }

    @Bean
    JsonMapperBuilderCustomizer strictInput() {
        return builder -> builder.withCoercionConfig(
                        String.class,
                        c -> c.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
                .withCoercionConfig(
                        long.class,
                        c -> c.setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail));
    }
}
