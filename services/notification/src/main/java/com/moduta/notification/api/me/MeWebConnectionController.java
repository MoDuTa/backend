package com.moduta.notification.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.WebConnectionResponse;
import com.moduta.notification.api.me.mapper.MeWebConnectionApiMapper;
import com.moduta.notification.application.popup.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송 */
@RestController
@RequestMapping("/me/notification/web-connections")
@RequiredArgsConstructor
@Slf4j
public class MeWebConnectionController {
    private final ManageWebConnection connections;
    private final ConfirmPopupDelivery confirm;
    private final MeWebConnectionApiMapper mapper;
    private final JsonMapper json;

    /** API-NTF-09 웹 접속 등록 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WebConnectionResponse.Registered> register(CurrentUser user) {
        return ApiResponse.of(mapper.registered(connections.execute(mapper.toCommand(user, null))));
    }

    /** API-NTF-10 웹 팝업 받기 */
    @GetMapping("/{connectionId}/popups")
    public void poll(
            CurrentUser user,
            @PathVariable String connectionId,
            HttpServletRequest request,
            HttpServletResponse response)
            throws IOException {
        var result = connections.execute(mapper.toCommand(user, connectionId));
        byte[] body = json.writeValueAsBytes(ApiResponse.of(mapper.polled(result)));
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        // 접수 기록이 늦어져도 클라이언트가 응답 끝을 알 수 있게 한다.
        response.setContentLength(body.length);
        boolean hasPopups = !result.getPopups().isEmpty();
        // 접수 기록 중인 Tomcat 연결에 Gateway의 다음 요청이 줄 서지 않게 한다.
        if (hasPopups && "HTTP/1.1".equals(request.getProtocol())) {
            response.setHeader(HttpHeaders.CONNECTION, "close");
        }
        response.getOutputStream().write(body);
        response.flushBuffer();
        if (!hasPopups) return;
        try {
            confirm.execute(result);
        } catch (RuntimeException failure) {
            // 응답은 이미 나갔다. 본문과 접속 정보를 로그에 남기지 않고 UNKNOWN을 유지한다.
            log.warn(
                    "웹 팝업 접수 기록 실패. 결과 불명 {}건, 오류 유형 {}",
                    result.getPopups().size(),
                    failure.getClass().getSimpleName());
        }
    }
}
