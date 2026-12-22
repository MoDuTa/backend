package com.moduta.common.web.auth;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.user.CurrentUser;
import jakarta.servlet.ServletRequest;
import org.jspecify.annotations.Nullable;

/**
 * 내부 토큰을 확인한 요청의 신뢰 헤더.
 *
 * @param caller 부른 모듈. 바깥에서 온 요청이면 {@link ServiceModule#GATEWAY}
 * @param callerNames 부른 배포 단위
 * @param tenantId 대상 지자체({@code X-Tenant-ID})
 * @param user 로그인한 사람. Gateway가 넘긴 로그인 요청에만 있다
 */
public record TrustedRequest(
        ServiceModule caller,
        DeploymentNames callerNames,
        @Nullable TenantId tenantId,
        @Nullable CurrentUser user) {

    private static final String ATTRIBUTE = TrustedRequest.class.getName();

    public static @Nullable TrustedRequest find(ServletRequest request) {
        return (TrustedRequest) request.getAttribute(ATTRIBUTE);
    }

    void bindTo(ServletRequest request) {
        request.setAttribute(ATTRIBUTE, this);
    }
}
