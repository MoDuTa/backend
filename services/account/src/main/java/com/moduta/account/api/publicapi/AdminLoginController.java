package com.moduta.account.api.publicapi;

import com.moduta.account.api.publicapi.dto.*;
import com.moduta.account.api.publicapi.mapper.PublicLoginApiMapper;
import com.moduta.account.application.session.LoginAdmin;
import com.moduta.account.application.session.LoginDriver;
import com.moduta.common.core.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.*;
import org.springframework.web.bind.annotation.*;

/** F-ACC-03 로그인 */
@RestController
@RequiredArgsConstructor
public class AdminLoginController {
    private final LoginAdmin login;
    private final LoginDriver driver;

    private final PublicLoginApiMapper mapper;
    // API-ACC-09 관리자 로그인
    @PostMapping("/account/logins/admin")
    public ApiResponse<LoginAdminResponse> login(@Valid @RequestBody LoginAdminRequest request) {
        return ApiResponse.of(mapper.toResponse(login.execute(mapper.toCommand(request))));
    }

    // API-ACC-10 배송기사 로그인
    @PostMapping("/account/logins/driver")
    public ApiResponse<LoginAdminResponse> loginDriver(@Valid @RequestBody LoginAdminRequest request) {
        return ApiResponse.of(mapper.toResponse(driver.execute(mapper.toCommand(request))));
    }
}
