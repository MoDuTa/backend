package com.moduta.common.web.auth;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** {@code /internal/**}를 부른 서비스가 그 API의 호출자인지 확인한다. */
final class InternalCallInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(InternalCallInterceptor.class);

    private final CommonErrorCodes codes;

    InternalCallInterceptor(CommonErrorCodes codes) {
        this.codes = codes;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        AllowedCallers allowed = allowedCallers(method);
        if (allowed == null) {
            log.error("내부 API에 @AllowedCallers가 없어 거절했습니다: {}", method.getShortLogMessage());
            throw codes.exception(CommonError.CALLER_NOT_ALLOWED);
        }
        TrustedRequest trusted = TrustedRequest.find(request);
        if (trusted == null || !Arrays.asList(allowed.value()).contains(trusted.caller())) {
            throw codes.exception(CommonError.CALLER_NOT_ALLOWED);
        }
        return true;
    }

    private static @Nullable AllowedCallers allowedCallers(HandlerMethod method) {
        AllowedCallers onMethod = method.getMethodAnnotation(AllowedCallers.class);
        return onMethod != null
                ? onMethod
                : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), AllowedCallers.class);
    }
}
