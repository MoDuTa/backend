package com.moduta.common.web.user;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.web.auth.TrustedRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** {@code CurrentUser}와 {@code Optional<CurrentUser>} 매개변수를 채운다. */
public final class CurrentUserArgumentResolver implements HandlerMethodArgumentResolver {

    private final CommonErrorCodes codes;

    public CurrentUserArgumentResolver(CommonErrorCodes codes) {
        this.codes = codes;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.nestedIfOptional().getNestedParameterType() == CurrentUser.class;
    }

    @Override
    public Object resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer container,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        TrustedRequest trusted = request == null ? null : TrustedRequest.find(request);
        CurrentUser user = trusted == null ? null : trusted.user();
        if (parameter.getParameterType() == Optional.class) {
            return Optional.ofNullable(user);
        }
        if (user == null) {
            throw codes.exception(CommonError.LOGIN_REQUIRED);
        }
        return user;
    }
}
