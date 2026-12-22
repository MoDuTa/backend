package com.moduta.common.web;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.common.web.auth.TenantScopedRequest;
import com.moduta.common.web.auth.TrustedRequest;
import com.moduta.common.web.user.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 공통 처리를 거치는지 보는 작은 지역 서비스 */
@SpringBootApplication
class ProbeApplication {

    @RestController
    static class ProbeController {

        @GetMapping("/me/station/user")
        ApiResponse<CurrentUser> user(CurrentUser user) {
            return ApiResponse.of(user);
        }

        @GetMapping("/station/maybe-user")
        ApiResponse<Boolean> maybeUser(Optional<CurrentUser> user) {
            return ApiResponse.of(user.isPresent());
        }

        @GetMapping("/station/list")
        PageResponse<String> list(@RequestParam(defaultValue = "20") @Max(100) int size) {
            return PageResponse.of(List.of("a"), null, size);
        }

        @GetMapping("/station/log")
        ApiResponse<Map<String, String>> log() {
            return ApiResponse.of(MDC.getCopyOfContextMap());
        }

        @GetMapping("/station/reject")
        void reject() {
            throw new BusinessException(ProbeErrorCode.STN_STATION_CLOSED);
        }

        @GetMapping("/station/remote")
        void remote() {
            throw RemoteCallException.noResponse("tenant", new IOException("비밀 주소"));
        }

        @GetMapping("/station/bug")
        void bug() {
            throw new IllegalStateException("SELECT secret FROM hidden");
        }

        @PostMapping("/internal/station/items/{itemId}")
        @AllowedCallers({ServiceModule.INTEGRATION, ServiceModule.TENANT})
        ApiResponse<String> internal(@Valid @RequestBody ItemRequest body) {
            return ApiResponse.of(body.getName());
        }

        @PostMapping("/internal/station/keys/{itemId}")
        @AllowedCallers({ServiceModule.INTEGRATION, ServiceModule.TENANT})
        ApiResponse<IdempotencyKey> key(IdempotencyKey key) {
            return ApiResponse.of(key);
        }

        @PostMapping("/admin/station/keys")
        ApiResponse<IdempotencyKey> userKey(IdempotencyKey key) {
            return ApiResponse.of(key);
        }

        @AllowedCallers({ServiceModule.RENTAL_CENTRAL, ServiceModule.RENTAL_REGIONAL})
        @GetMapping("/internal/station/caller")
        String caller(HttpServletRequest request) {
            return Objects.requireNonNull(TrustedRequest.find(request))
                    .callerNames()
                    .address();
        }

        @AllowedCallers(ServiceModule.GATEWAY)
        @GetMapping("/internal/station/for-gateway")
        ApiResponse<String> forGateway() {
            return ApiResponse.of("ok");
        }

        @GetMapping("/internal/station/forgotten")
        ApiResponse<String> forgotten() {
            return ApiResponse.of("열리면 안 됨");
        }
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    static class ItemRequest implements TenantScopedRequest {
        private String tenantId;

        @NotBlank
        private String name;
    }

    @Getter
    @RequiredArgsConstructor
    enum ProbeErrorCode implements ErrorCode {
        STN_STATION_CLOSED(409, "폐쇄한 대여소입니다.");

        private final int status;
        private final String message;
    }
}
