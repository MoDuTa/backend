package com.moduta.common.web.auth;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.error.ErrorResponseWriter;
import com.moduta.common.web.user.CurrentUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 신뢰 헤더를 읽기 전에 부른 곳을 확인한다(디렉터리 설계 4.10).
 *
 * <p>로그인과 역할은 Gateway가 이미 확인했으므로 다시 보지 않는다.
 */
final class TrustedRequestFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TrustedRequestFilter.class);

    /** 로그에 그대로 남으므로 줄바꿈 같은 글자를 받지 않는다. */
    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9._:-]{1,80}");

    private final DeploymentNames self;
    private final ServiceModule module;
    private final InternalTokenVerifier tokens;
    private final BusinessNumbers numbers;
    private final ErrorResponseWriter errors;
    private final boolean local;

    TrustedRequestFilter(
            DeploymentNames self,
            ServiceModule module,
            InternalTokenVerifier tokens,
            BusinessNumbers numbers,
            ErrorResponseWriter errors,
            boolean local) {
        this.self = self;
        this.module = module;
        this.tokens = tokens;
        this.numbers = numbers;
        this.errors = errors;
        this.local = local;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = path(request);
        return path.equals("/actuator/health")
                || path.startsWith("/actuator/health/")
                || path.equals("/actuator/prometheus")
                || (local && (path.startsWith("/swagger-ui") || path.startsWith("/v3/api-docs")));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            LogContext.put(LogContext.REQUEST_ID, requestId(request));
            LogContext.put(LogContext.SERVICE, self.serviceName());
            self.tenantId().ifPresent(id -> LogContext.put(LogContext.TENANT_ID, id.value()));

            CommonError rejection = authenticate(request);
            if (rejection != null) {
                errors.write(response, rejection);
                return;
            }
            chain.doFilter(request, response);
        } finally {
            LogContext.clear();
        }
    }

    /** 통과하면 null을, 아니면 거절 이유를 돌려준다. */
    private @Nullable CommonError authenticate(HttpServletRequest request) {
        String serviceName = request.getHeader(ModutaHeaders.INTERNAL_SERVICE);
        String token = request.getHeader(ModutaHeaders.INTERNAL_TOKEN);
        if (serviceName == null || token == null) {
            log.warn("내부 인증 헤더가 없는 요청을 거절했습니다");
            return CommonError.INTERNAL_AUTH_REQUIRED;
        }
        ServiceModule caller = ServiceModule.ofCaller(serviceName, module).orElse(null);
        TenantId tenantId;
        CurrentUser user;
        try {
            tenantId = tenantId(request);
            // 토큰을 확인하기 전에는 쓰지 않는다
            user = caller == ServiceModule.GATEWAY ? CurrentUser.from(request) : null;
        } catch (IllegalArgumentException e) {
            log.warn("신뢰 헤더의 형식이 틀린 요청을 거절했습니다");
            return CommonError.INVALID_REQUEST;
        }

        DeploymentNames callerNames = callerNames(caller, tenantId);
        if (caller == null || callerNames == null || !tokens.matches(callerNames, token)) {
            log.warn("내부 토큰이 맞지 않는 요청을 거절했습니다");
            return CommonError.INTERNAL_AUTH_REQUIRED;
        }
        if (self.tenantId().isPresent() && !self.tenantId().get().equals(tenantId)) {
            log.warn("다른 지자체의 요청을 거절했습니다: caller={}, tenantId={}", callerNames.address(), tenantId);
            return CommonError.TENANT_MISMATCH;
        }
        if (caller == ServiceModule.GATEWAY && InternalPaths.isInternal(path(request))) {
            log.warn("Gateway를 거쳐 온 내부 API 요청을 거절했습니다");
            return CommonError.CALLER_NOT_ALLOWED;
        }

        if (tenantId != null) {
            LogContext.put(LogContext.TENANT_ID, tenantId.value());
        }
        if (user != null) {
            LogContext.put(LogContext.USER_ID, user.userId());
        }
        new TrustedRequest(caller, callerNames, tenantId, user).bindTo(request);
        return null;
    }

    /** 지역 서비스는 자기 지자체 번호를 적었을 때만 자기 토큰과 맞는다. */
    private static @Nullable DeploymentNames callerNames(@Nullable ServiceModule caller, @Nullable TenantId tenantId) {
        if (caller == null) {
            return null;
        }
        if (!caller.isRegional()) {
            return caller.central();
        }
        return tenantId == null ? null : caller.region(tenantId);
    }

    private static @Nullable TenantId tenantId(HttpServletRequest request) {
        String value = request.getHeader(ModutaHeaders.TENANT_ID);
        return value == null ? null : new TenantId(value);
    }

    private String requestId(HttpServletRequest request) {
        String value = request.getHeader(ModutaHeaders.REQUEST_ID);
        return value != null && REQUEST_ID.matcher(value).matches() ? value : numbers.next();
    }

    /** 컨테이너가 {@code ..}와 인코딩을 푼 경로. 원문 주소로 비교하면 예외 경로를 흉내 낼 수 있다. */
    private static String path(HttpServletRequest request) {
        String info = request.getPathInfo();
        return info == null ? request.getServletPath() : request.getServletPath() + info;
    }
}
