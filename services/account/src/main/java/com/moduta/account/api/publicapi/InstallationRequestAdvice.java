package com.moduta.account.api.publicapi;

import static com.moduta.account.domain.AccountError.ACC_INVALID_REQUEST;

import com.moduta.account.api.publicapi.dto.AccountRecoveryRequest;
import com.moduta.account.application.port.InstallationRequest;
import com.moduta.account.application.signup.FindLoginId;
import com.moduta.account.application.signup.ResetCitizenPassword;
import com.moduta.account.domain.InstallationSignature;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** F-ACC-06 시민 비밀번호 재설정·F-ACC-33 시민 계정 복구·F-ACC-36 시민 아이디 찾기. 역직렬화 전 원래 바이트로 대조한다. */
@ControllerAdvice(assignableTypes = {LoginIdLookupController.class, AccountRecoveryController.class})
final class InstallationRequestAdvice extends RequestBodyAdviceAdapter implements InstallationRequest {
    private static final String DIGEST = InstallationRequestAdvice.class.getName() + ".digest";
    private static final int MAX_BODY = 1024 * 1024;
    private final boolean enabled;

    InstallationRequestAdvice(@Value("${moduta.account.sms-installation.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
        return enabled
                && (type == LoginIdLookupController.Check.class
                        || type == ResetCitizenPassword.Command.class
                        || type == FindLoginId.Command.class
                        || type == AccountRecoveryRequest.class);
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage input,
            MethodParameter parameter,
            Type type,
            Class<? extends HttpMessageConverter<?>> converter)
            throws IOException {
        var bytes = input.getBody().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) throw ACC_INVALID_REQUEST.failure();
        var request = current();
        if (request == null) throw ACC_INVALID_REQUEST.failure();
        request.setAttribute(DIGEST, InstallationSignature.digest(bytes));
        return new HttpInputMessage() {
            private final InputStream body = new ByteArrayInputStream(bytes);

            @Override
            public InputStream getBody() {
                return body;
            }

            @Override
            public HttpHeaders getHeaders() {
                return input.getHeaders();
            }
        };
    }

    private static @Nullable HttpServletRequest current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs
                ? attrs.getRequest()
                : null;
    }

    private static @Nullable String single(String name) {
        var request = current();
        if (request == null) return null;
        var values = request.getHeaders(name);
        if (!values.hasMoreElements()) return null;
        var value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }

    @Override
    public @Nullable String publicKey() {
        return single("X-Installation-Key");
    }

    @Override
    public @Nullable String nonce() {
        return single("X-Installation-Nonce");
    }

    @Override
    public @Nullable String signature() {
        return single("X-Installation-Signature");
    }

    @Override
    public @Nullable String bodyDigest() {
        var request = current();
        return request == null ? null : (String) request.getAttribute(DIGEST);
    }
}
