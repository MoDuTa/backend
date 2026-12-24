package com.moduta.account.api.internal;

import com.moduta.account.api.internal.dto.*;
import com.moduta.account.api.internal.mapper.InternalSessionApiMapper;
import com.moduta.account.application.session.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.auth.AllowedCallers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.*;
import org.springframework.web.bind.annotation.*;

/** F-ACC-19 서명 공개키 제공, F-ACC-20 세션·계정 상태 확인 */
@RestController
@RequiredArgsConstructor
@AllowedCallers(ServiceModule.GATEWAY)
@RequestMapping("/internal/account")
public class InternalSessionController {
    private final SigningKeys keys;
    private final CheckSession check;

    private final InternalSessionApiMapper mapper;
    // API-ACC-56 서명 공개키 제공
    @GetMapping("/signing-keys")
    public ApiResponse<SigningKeysResponse> keys() {
        return ApiResponse.of(mapper.toResponse(keys.execute()));
    }
    // API-ACC-57 세션·계정 상태 확인
    @PostMapping("/session-checks")
    public ApiResponse<CheckSessionResponse> check(@Valid @RequestBody CheckSessionRequest request) {
        return ApiResponse.of(mapper.toResponse(check.execute(mapper.toCommand(request))));
    }
}
