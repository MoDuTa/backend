package com.moduta.common.client;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.service.ServiceModule;
import java.io.IOException;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.support.HttpRequestWrapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.UriComponentsBuilder;

/** 상대의 주소를 정하고 내부 헤더를 붙인다. 응답이 없으면 {@link RemoteCallException}을 던진다. */
final class InternalCallInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger(InternalCallInterceptor.class);

    private final ServiceModule target;
    private final DeploymentNames self;
    private final ServiceAddresses addresses;
    private final BusinessNumbers numbers;
    private final String token;
    private final int retries;

    InternalCallInterceptor(
            ServiceModule target,
            DeploymentNames self,
            ServiceAddresses addresses,
            BusinessNumbers numbers,
            String token,
            int retries) {
        this.target = target;
        this.self = self;
        this.addresses = addresses;
        this.numbers = numbers;
        this.token = token;
        this.retries = retries;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "DB 트랜잭션 안에서 %s를 불렀습니다. 의도를 기록해 커밋한 뒤 부르세요(공통 API·DB 규격 3.2의 7번)".formatted(target.moduleName()));
        }

        HttpHeaders headers = request.getHeaders();
        TenantId tenantId = tenantId(headers);
        if (tenantId != null) {
            headers.set(ModutaHeaders.TENANT_ID, tenantId.value());
        }
        headers.set(ModutaHeaders.INTERNAL_SERVICE, self.serviceName());
        headers.set(ModutaHeaders.INTERNAL_TOKEN, token);
        String requestId = LogContext.requestId();
        headers.set(ModutaHeaders.REQUEST_ID, requestId == null ? numbers.next() : requestId);

        HttpRequest addressed = new AddressedRequest(request, addresses.baseUrl(address(tenantId)));
        int attempts = headers.containsHeader(ModutaHeaders.IDEMPOTENCY_KEY) ? 1 + retries : 1;
        for (int attempt = 1; ; attempt++) {
            try (ClientHttpResponse response = execution.execute(addressed, body)) {
                // 본문을 받다가 끊긴 것도 '응답 없음'으로 다루려고 여기서 다 읽는다
                return BufferedResponse.read(response);
            } catch (IOException e) {
                if (attempt >= attempts) {
                    throw RemoteCallException.noResponse(target.moduleName(), e);
                }
                log.warn("{}가 응답하지 않아 같은 멱등 키로 다시 부릅니다", target.moduleName());
            }
        }
    }

    /** 부르는 쪽이나 받는 쪽이 지역이면 그 지자체 번호를 함께 보낸다(공통 API·DB 규격 3.2의 3번). */
    private @Nullable TenantId tenantId(HttpHeaders headers) {
        String given = headers.getFirst(ModutaHeaders.TENANT_ID);
        TenantId requested = given == null ? null : new TenantId(given);
        TenantId own = self.tenantId().orElse(null);
        if (own != null) {
            if (requested != null && !requested.equals(own)) {
                throw new IllegalArgumentException("지역 서비스는 다른 지자체(" + requested + ")의 일로 부르지 않습니다");
            }
            return own;
        }
        if (target.isRegional() && requested == null) {
            throw new IllegalArgumentException(
                    "중앙에서 지역 서비스 %s를 부를 때는 X-Tenant-ID를 매개변수로 넘겨야 합니다".formatted(target.moduleName()));
        }
        return requested;
    }

    private DeploymentNames address(@Nullable TenantId tenantId) {
        return target.isRegional() && tenantId != null ? target.region(tenantId) : target.central();
    }

    /** 지자체 번호로 정한 상대에게 가도록 주소만 바꾼 요청 */
    private static final class AddressedRequest extends HttpRequestWrapper {

        private final URI uri;

        AddressedRequest(HttpRequest request, String baseUrl) {
            super(request);
            URI base = URI.create(baseUrl);
            uri = UriComponentsBuilder.fromUri(request.getURI())
                    .scheme(base.getScheme())
                    .host(base.getHost())
                    .port(base.getPort())
                    .build(true)
                    .toUri();
        }

        @Override
        public URI getURI() {
            return uri;
        }
    }
}
