package com.moduta.common.web.auth;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import java.lang.reflect.Type;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** 본문의 지자체 번호를 {@code X-Tenant-ID}와 대조한다. */
@ControllerAdvice
final class TenantScopedRequestAdvice extends RequestBodyAdviceAdapter {

    private final CommonErrorCodes codes;

    TenantScopedRequestAdvice(CommonErrorCodes codes) {
        this.codes = codes;
    }

    @Override
    public boolean supports(
            MethodParameter parameter, Type targetType, Class<? extends HttpMessageConverter<?>> converterType) {
        return TenantScopedRequest.class.isAssignableFrom(
                ResolvableType.forType(targetType).toClass());
    }

    @Override
    public Object afterBodyRead(
            Object body,
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        TenantId header = headerTenantId();
        String tenantId = ((TenantScopedRequest) body).getTenantId();
        if (header != null && tenantId != null && !header.value().equals(tenantId)) {
            throw codes.exception(CommonError.TENANT_MISMATCH);
        }
        return body;
    }

    private static @Nullable TenantId headerTenantId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            return null;
        }
        TrustedRequest trusted = TrustedRequest.find(servlet.getRequest());
        return trusted == null ? null : trusted.tenantId();
    }
}
