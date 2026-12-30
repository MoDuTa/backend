package com.moduta.account.api.publicapi;

import com.moduta.account.application.session.*;
import com.moduta.common.core.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-32~34 시민 보안 변경 소셜 재인증 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/account")
public class SecuritySocialController {
    private final StartSecurityAuthorization start;
    private final CompleteSecurityAuthorization complete;

    // API-ACC-87 소셜 재인증 시작
    @PostMapping("/security-social-authorizations")
    public ApiResponse<?> start(@RequestBody StartSecurityAuthorization.Command command) {
        return ApiResponse.of(start.execute(command));
    }

    // API-ACC-88 소셜 재인증 완료
    @PostMapping("/security-social-callbacks")
    public ApiResponse<?> complete(@RequestBody CompleteSecurityAuthorization.Command command) {
        return ApiResponse.of(complete.execute(command));
    }
}
