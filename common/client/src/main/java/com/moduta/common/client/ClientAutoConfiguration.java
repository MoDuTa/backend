package com.moduta.common.client;

import com.moduta.common.core.deployment.DeploymentAutoConfiguration;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.service.ServiceModule;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 그룹 이름이 모듈 이름({@code payment}, {@code rental-central})인 HTTP Interface에 공통 설정을 얹는다.
 *
 * <pre>{@code
 * @Configuration
 * @ImportHttpServices(group = "payment", types = PaymentClient.class)
 * class ClientConfig {}
 * }</pre>
 *
 * <p>제한 시간이나 재시도가 다르면 {@code moduta.client.groups.{그룹 이름}}에 적는다. 같은 상대라도 API마다 다르면 {@code rental-central--quick}처럼
 * {@code --} 뒤에 구분을 붙여 그룹을 나눈다.
 *
 * <p>다른 이름의 그룹(AI 예측 API 등 바깥 시스템)에는 손대지 않는다. 내부 토큰이 바깥으로 나가지 않게 하려는 것이다.
 */
@AutoConfiguration(
        after = {DeploymentAutoConfiguration.class, JacksonAutoConfiguration.class},
        before = HttpServiceClientAutoConfiguration.class)
@ConditionalOnBean(DeploymentNames.class)
@EnableConfigurationProperties(ClientProperties.class)
public class ClientAutoConfiguration {

    @Bean
    RestClientHttpServiceGroupConfigurer internalServiceGroupConfigurer(
            DeploymentNames self,
            ServiceAddresses addresses,
            BusinessNumbers numbers,
            JsonMapper json,
            ClientProperties properties,
            @Value("${moduta.internal.token}") String token) {
        Set<String> unused = new TreeSet<>(properties.groups().keySet());
        return groups -> {
            groups.forEachGroup((group, client, proxy) -> {
                ServiceModule target = ServiceModule.ofModuleName(group.name().split("--", 2)[0])
                        .orElse(null);
                if (target == null) {
                    if (group.name().equals("rental")) {
                        throw new IllegalStateException(
                                "rental은 모듈이 둘입니다. 그룹 이름을 rental-central이나 rental-regional로 적으세요");
                    }
                    return;
                }
                unused.remove(group.name());
                // 실제 주소는 요청마다 지자체 번호를 보고 정한다
                client.baseUrl("http://" + target.moduleName())
                        .requestFactory(requestFactory(properties.timeout(group.name())))
                        .requestInterceptor(new InternalCallInterceptor(
                                target, self, addresses, numbers, token, properties.retries(group.name())))
                        .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                            throw RemoteCallException.error(
                                    target.moduleName(),
                                    response.getStatusCode().value(),
                                    errorCode(json, response));
                        });
            });
            if (!unused.isEmpty()) {
                throw new IllegalStateException("moduta.client.groups에 적은 이름의 서비스 호출 그룹이 없습니다: " + unused);
            }
        };
    }

    private static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        return factory;
    }

    /** 상대의 공통 오류 응답에서 코드를 읽는다. 형식이 다르면(중간 장비의 응답 등) null이다. */
    private static @Nullable String errorCode(JsonMapper json, ClientHttpResponse response) throws IOException {
        try {
            JsonNode code = json.readTree(response.getBody()).path("code");
            return code.isString() ? code.asString() : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
