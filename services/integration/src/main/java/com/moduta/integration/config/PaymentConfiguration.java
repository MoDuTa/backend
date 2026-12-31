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
                var response = client.send(request, body);
                var data = response.path("data");
                if ("LINKED".equals(data.path("outcome").asString(""))
                        && request.equals(data.path("reflectRequestId").asString(""))) {
                    String first = data.path("firstReflectRequestId").asString("");
                    String tenant = body.path("tenantId").asString("");
                    // 재참여 후에는 옛 지역의 번호를 조회할 수 없으므로 저장 응답으로 대조한다.
                    if (!first.isBlank()
                            && !request.equals(first)
                            && !tenant.isBlank()
                            && tenant.equals(data.path("saved").path("tenantId").asString(""))) {
                        // API-PAY-15의 저장 증빙은 보조 조회의 무응답·NONE으로 무효화하지 않는다.
                        JsonNode rows;
                        try {
                            rows = find(tenant, first).path("data").path("items");
                        } catch (RuntimeException unavailable) {
                            return response;
                        }
                        if (rows.isArray()
                                && rows.size() == 1
                                && first.equals(
                                        rows.path(0).path("reflectRequestId").asString(""))
                                && "SAVED".equals(rows.path(0).path("outcome").asString(""))
                                && (!data.path("paymentId").equals(rows.path(0).path("paymentId"))
                                        || !data.path("saved")
                                                .equals(rows.path(0).path("saved")))) {
                            throw new IllegalStateException("최초 결제 저장 결과 불일치");
                        }
                    }
                }
                return response;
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
