package com.moduta.prediction.config;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.domain.refresh.RefreshTiming;
import com.moduta.prediction.infra.client.ai.PredictionApiAdapter;
import com.moduta.prediction.infra.client.fieldops.FieldOpsClient;
import java.net.http.HttpClient;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.json.JsonMapper;

/** 예측 갱신의 기준값과 부르는 상대(F-PRD-05). */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RefreshProperties.class, AiProperties.class})
@ImportHttpServices(group = "field-ops", types = FieldOpsClient.class)
public class RefreshConfig {

    @Bean
    RefreshTiming refreshTiming(RefreshProperties properties) {
        return properties.toTiming();
    }

    @Bean
    PredictionApiPort predictionApi(
            AiProperties properties, DeploymentNames names, BusinessNumbers numbers, JsonMapper json) {
        String tenantId = names.tenantId().orElseThrow().value();
        if (properties.token().isBlank()) {
            log.warn("AI 전용 토큰(moduta.ai.token)이 없어 예측 API가 요청을 거절합니다");
        }
        return new PredictionApiAdapter(
                aiClient(properties, properties.timeout(), tenantId),
                aiClient(properties, properties.readyTimeout(), tenantId),
                properties.timeout(),
                tenantId,
                numbers,
                json);
    }

    /** 공통 클라이언트를 쓰지 않는다. 쓰면 우리 내부 토큰이 AI 서버로 나간다. */
    private static RestClient aiClient(AiProperties properties, Duration timeout, String tenantId) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.readyTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Service", "prediction")
                .defaultHeader("X-Internal-Token", properties.token())
                .defaultHeader("X-Tenant-ID", tenantId)
                .build();
    }
}
