package com.moduta.simulator.config;

import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.simulator.infra.client.rental.RentalDeviceClient;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가상 단말이 실물 단말처럼 Gateway의 {@code /device} 구역을 부르는 설정(D-SIM-16).
 *
 * <p>그룹 이름을 모듈 이름과 다르게 둔다. 모듈 이름이면 common:client가 내부 토큰과 내부 헤더를 붙인다.
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = DeviceGatewayConfig.GROUP, types = RentalDeviceClient.class)
public class DeviceGatewayConfig {

    static final String GROUP = "device-gateway";
    /** API 명세서 3.5의 응답 대기 시간 */
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    @Bean
    RestClientHttpServiceGroupConfigurer deviceGatewayGroupConfigurer(ServiceAddresses addresses, JsonMapper json) {
        String gateway = ServiceModule.GATEWAY.moduleName();
        return groups -> groups.filterByName(GROUP)
                .forEachClient((group, client) -> client.baseUrl(addresses.baseUrl(ServiceModule.GATEWAY.central()))
                        .requestFactory(requestFactory())
                        .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                            throw RemoteCallException.error(
                                    gateway, response.getStatusCode().value(), errorCode(json, response));
                        }));
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        factory.setReadTimeout(TIMEOUT);
        return factory;
    }

    /** 공통 오류 응답이 아니면(중간 장비의 응답 등) null */
    private static @Nullable String errorCode(JsonMapper json, ClientHttpResponse response) throws IOException {
        try {
            JsonNode code = json.readTree(response.getBody()).path("code");
            return code.isString() ? code.stringValue() : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
