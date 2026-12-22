package com.moduta.common.web.auth;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.service.ServiceModule;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerMapping;

/** {@code Idempotency-Key}를 검증한 호출 주체와 함께 컨트롤러에 넘긴다. */
final class IdempotencyKeyArgumentResolver implements HandlerMethodArgumentResolver {

    private final CommonErrorCodes codes;

    IdempotencyKeyArgumentResolver(CommonErrorCodes codes) {
        this.codes = codes;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == IdempotencyKey.class;
    }

    @Override
    public Object resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer container,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        TrustedRequest trusted = request == null ? null : TrustedRequest.find(request);
        if (request == null || trusted == null) {
            throw codes.exception(CommonError.INTERNAL_AUTH_REQUIRED);
        }
        String value = request.getHeader(ModutaHeaders.IDEMPOTENCY_KEY);
        if (value == null || value.isBlank() || value.length() > IdempotencyKey.MAX_LENGTH) {
            throw codes.exception(CommonError.INVALID_REQUEST);
        }
        return IdempotencyKey.of(value, actor(trusted), trusted.tenantId(), pathVariables(request));
    }

    private RequestActor actor(TrustedRequest trusted) {
        if (trusted.caller() != ServiceModule.GATEWAY) {
            return RequestActor.service(trusted.callerNames());
        }
        if (trusted.user() == null) {
            // 공개 요청은 주체를 가릴 수 없어 공통 멱등 키를 쓰지 않는다
            throw codes.exception(CommonError.LOGIN_REQUIRED);
        }
        return RequestActor.user(trusted.user().userId());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> pathVariables(HttpServletRequest request) {
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        return variables == null ? Map.of() : (Map<String, String>) variables;
    }
}
