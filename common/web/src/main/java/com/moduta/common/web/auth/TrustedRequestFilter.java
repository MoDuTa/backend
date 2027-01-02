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
    private final InternalTokenVerifier tokens;
    private final BusinessNumbers numbers;
    private final ErrorResponseWriter errors;
    private final boolean local;

    TrustedRequestFilter(
            DeploymentNames self,
            InternalTokenVerifier tokens,
            BusinessNumbers numbers,
            ErrorResponseWriter errors,
            boolean local) {
        this.self = self;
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
            String requestId = request.getHeader(ModutaHeaders.REQUEST_ID);
            boolean validRequestId =
                    requestId != null && REQUEST_ID.matcher(requestId).matches();
            LogContext.put(LogContext.REQUEST_ID, validRequestId ? requestId : numbers.next());
            LogContext.put(LogContext.SERVICE, self.serviceName());
            self.tenantId().ifPresent(id -> LogContext.put(LogContext.TENANT_ID, id.value()));

            CommonError rejection = authenticate(request, validRequestId);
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
    private @Nullable CommonError authenticate(HttpServletRequest request, boolean validRequestId) {
        String serviceName = request.getHeader(ModutaHeaders.INTERNAL_SERVICE);
        String token = request.getHeader(ModutaHeaders.INTERNAL_TOKEN);
        if (serviceName == null || token == null) {
            log.warn("내부 인증 헤더가 없는 요청을 거절했습니다");
            return CommonError.INTERNAL_AUTH_REQUIRED;
        }
        TenantId tenantId = null;
        boolean isTenantIdMalformed = false;
        try {
            tenantId = tenantId(request);
        } catch (IllegalArgumentException e) {
            isTenantIdMalformed = true;
        }

        Caller caller = caller(serviceName, token, tenantId);
        if (caller == null) {
            // 지역 서비스는 지자체 번호로 토큰을 찾으므로, 번호의 형식이 틀리면 여기서 걸린다
            log.warn("내부 토큰이 맞지 않는 요청을 거절했습니다: 지자체 번호 형식 {}", isTenantIdMalformed ? "틀림" : "정상");
            return CommonError.INTERNAL_AUTH_REQUIRED;
        }
        // 인프라 작업은 요청 번호를 직접 보내야 하며 중앙 tenant의 내부 조회만 부를 수 있다.
        // 개별 조회 권한은 InternalCallInterceptor가 @AllowedCallers로 확인한다.
        if (caller.module() == ServiceModule.INFRA) {
            String reason = infraRejection(request, validRequestId);
            if (reason != null) {
                log.warn("인프라 호출을 거절했습니다. reason={}", reason);
                return CommonError.CALLER_NOT_ALLOWED;
            }
        }
        if (isTenantIdMalformed) {
            log.warn("지자체 번호의 형식이 틀린 요청을 거절했습니다: caller={}", caller.names().address());
            return CommonError.INVALID_REQUEST;
        }
        if (self.tenantId().isPresent() && !self.tenantId().get().equals(tenantId)) {
            log.warn(
                    "다른 지자체의 요청을 거절했습니다: caller={}, tenantId={}", caller.names().address(), tenantId);
            return CommonError.TENANT_MISMATCH;
        }
        CurrentUser user;
        try {
            // 사용자 헤더는 Gateway가 넣은 것만 믿는다
            user = caller.module() == ServiceModule.GATEWAY ? CurrentUser.from(request) : null;
        } catch (IllegalArgumentException e) {
            log.warn("사용자 헤더의 형식이 틀린 요청을 거절했습니다");
            return CommonError.INVALID_REQUEST;
        }

        if (tenantId != null) {
            LogContext.put(LogContext.TENANT_ID, tenantId.value());
        }
        if (user != null) {
            LogContext.put(LogContext.USER_ID, user.userId());
        }
        new TrustedRequest(caller.module(), caller.names(), tenantId, user).bindTo(request);
        return null;
    }

    private @Nullable String infraRejection(HttpServletRequest request, boolean validRequestId) {
        if (!ServiceModule.TENANT.serviceName().equals(self.serviceName())) return "TARGET_NOT_ALLOWED";
        if (!"GET".equals(request.getMethod())) return "METHOD_NOT_ALLOWED";
        if (!path(request).startsWith("/internal/")) return "PATH_NOT_ALLOWED";
        if (request.getHeader(ModutaHeaders.TENANT_ID) != null) return "TENANT_HEADER_PRESENT";
        if (!validRequestId) {
            return request.getHeader(ModutaHeaders.REQUEST_ID) == null ? "REQUEST_ID_MISSING" : "REQUEST_ID_INVALID";
        }
        return null;
    }

    /** 토큰으로 확인한 부른 쪽 */
    private record Caller(ServiceModule module, DeploymentNames names) {}

    /** 같은 이름을 쓰는 중앙과 지역 가운데 토큰이 맞는 쪽을 찾는다. 지역은 자기 지자체 번호를 적었을 때만 맞는다. */
    private @Nullable Caller caller(String serviceName, String token, @Nullable TenantId tenantId) {
        for (ServiceModule module : ServiceModule.named(serviceName)) {
            if (module.isRegional() && tenantId == null) {
                continue;
            }
            DeploymentNames names =
                    module.isRegional() && tenantId != null ? module.region(tenantId) : module.central();
            if (tokens.matches(names, token)) {
                return new Caller(module, names);
            }
        }
        return null;
    }

    private static @Nullable TenantId tenantId(HttpServletRequest request) {
        String value = request.getHeader(ModutaHeaders.TENANT_ID);
        return value == null ? null : new TenantId(value);
    }

    /** 컨테이너가 {@code ..}와 인코딩을 푼 경로. 원문 주소로 비교하면 예외 경로를 흉내 낼 수 있다. */
    private static String path(HttpServletRequest request) {
        String info = request.getPathInfo();
        return info == null ? request.getServletPath() : request.getServletPath() + info;
    }
}
