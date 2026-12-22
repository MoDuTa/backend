package com.moduta.common.web.testing;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.user.UserRole;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * MockMvc 요청에 신뢰 헤더를 붙인다.
 *
 * <pre>{@code
 * mvc.perform(get("/me/billing/passes").with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, userId)));
 * mvc.perform(post("/internal/bike/…").with(TrustedRequests.fromService(ServiceModule.INTEGRATION, TestNumbers.SEOUL)));
 * }</pre>
 */
public final class TrustedRequests implements RequestPostProcessor {

    private final Map<String, String> headers = new LinkedHashMap<>();

    private TrustedRequests(DeploymentNames caller) {
        headers.put(ModutaHeaders.INTERNAL_SERVICE, caller.serviceName());
        headers.put(ModutaHeaders.INTERNAL_TOKEN, TestInternalTokens.tokenOf(caller));
        caller.tenantId().ifPresent(this::tenant);
    }

    /** 바깥에서 Gateway를 거쳐 온 요청 */
    public static TrustedRequests fromGateway() {
        return new TrustedRequests(ServiceModule.GATEWAY.central());
    }

    /** 중앙 서비스가 부른 내부 호출 */
    public static TrustedRequests fromService(ServiceModule caller) {
        return new TrustedRequests(caller.central());
    }

    /** 지역 서비스가 부른 내부 호출 */
    public static TrustedRequests fromService(ServiceModule caller, TenantId tenantId) {
        return new TrustedRequests(caller.region(tenantId));
    }

    /** 대상 지자체. 지역 서비스로 가는 요청에는 반드시 있다. */
    public TrustedRequests tenant(TenantId tenantId) {
        return header(ModutaHeaders.TENANT_ID, tenantId.value());
    }

    /** 로그인한 사람 */
    public TrustedRequests user(UserRole role, String userId) {
        return header(ModutaHeaders.USER_ID, userId).header(ModutaHeaders.USER_ROLE, role.name());
    }

    /** 관리자와 배송기사의 소속 지자체 */
    public TrustedRequests userTenant(TenantId tenantId) {
        return header(ModutaHeaders.USER_TENANT_ID, tenantId.value());
    }

    public TrustedRequests idempotencyKey(String key) {
        return header(ModutaHeaders.IDEMPOTENCY_KEY, key);
    }

    /** 세션 값처럼 일부 API만 받는 헤더 */
    public TrustedRequests header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    @Override
    public MockHttpServletRequest postProcessRequest(MockHttpServletRequest request) {
        headers.forEach(request::addHeader);
        return request;
    }
}
