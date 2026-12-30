package com.moduta.account.api.me;

import com.moduta.account.application.session.*;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-32 시민 전화번호 변경, F-ACC-34 복구 코드 재발급 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/me/account")
public class AccountSecurityController {
    private final ReauthenticateCitizen reauthenticate;
    private final ReissueRecoveryCode reissue;

    // API-ACC-86 기존 수단 재인증
    @PostMapping("/security-reauths")
    public ApiResponse<?> reauthenticate(CurrentUser user, @RequestBody ReauthenticateCitizen.Command command) {
        return ApiResponse.of(reauthenticate.execute(user, command));
    }

    // API-ACC-84 복구 코드 교체
    @PostMapping("/recovery-codes")
    public ApiResponse<?> reissue(
            CurrentUser user, IdempotencyKey key, @RequestBody ReissueRecoveryCode.Command command) {
        return ApiResponse.of(reissue.execute(user, key, command));
    }
}
