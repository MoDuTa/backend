package com.moduta.common.web.error;

import com.moduta.common.core.error.CommonError;
import com.moduta.common.core.error.CommonErrorCodes;
import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.response.ErrorResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/** 컨트롤러에 닿기 전(필터)에 거절할 때 공통 오류 응답을 쓴다. */
public final class ErrorResponseWriter {

    private final CommonErrorCodes codes;
    private final JsonMapper json;

    public ErrorResponseWriter(CommonErrorCodes codes, JsonMapper json) {
        this.codes = codes;
        this.json = json;
    }

    public void write(HttpServletResponse response, CommonError error) throws IOException {
        ErrorCode code = codes.get(error);
        String requestId = Objects.requireNonNullElse(LogContext.requestId(), "");
        response.setStatus(code.getStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(ErrorResponse.of(code, code.getMessage(), requestId)));
    }
}
