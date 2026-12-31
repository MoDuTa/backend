package com.moduta.integration.config;

import com.moduta.integration.application.TransferRights.LegacyPayment;
import com.moduta.integration.infra.RightsClients;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Payment의 기관별 중복 기준 배포 및 대응표 승인 후 지역별 활성화. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "moduta.migration.payment", name = "enabled", havingValue = "true")
@ImportHttpServices(group = "payment", types = RightsClients.Payment.class)
class PaymentConfiguration {
    // 원천 시스템과 원문을 모두 대괄호로 감싼다. 예: methods[SOURCE][신용 카드/앱]=CARD
    @Bean
    @ConfigurationProperties("moduta.migration.payment.methods")
    Map<String, Map<String, String>> paymentMethods() {
        return new HashMap<>();
    }

    @Bean
    LegacyPayment legacyPayment(
            RightsClients.Payment client,
            JsonMapper json,
            @org.springframework.beans.factory.annotation.Qualifier("paymentMethods")
                    Map<String, Map<String, String>> methods) {
        return new LegacyPayment() {
            @Override
            public Optional<String> methodType(String source, String raw) {
                return Optional.ofNullable(
                        methods.getOrDefault(source, Map.of()).get(raw));
            }

            @Override
            public JsonNode send(String request, JsonNode body) {
                return client.send(request, body);
            }

            @Override
            public JsonNode find(String tenant, String request) {
                var body = json.createObjectNode().put("tenantId", tenant);
                body.putArray("reflectRequestIds").add(request);
                return client.find(body);
            }
        };
    }
}
