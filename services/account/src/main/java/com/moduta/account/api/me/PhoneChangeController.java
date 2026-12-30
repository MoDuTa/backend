package com.moduta.account.api.me;

import com.moduta.account.application.session.ChangeCitizenPhone;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-32 시민 전화번호 변경 */
@RestController
@RequiredArgsConstructor
public class PhoneChangeController {
    private final ChangeCitizenPhone change;

    // API-ACC-82 번호 변경
    @PostMapping("/me/account/phone-changes")
    public ApiResponse<?> change(
            CurrentUser user, IdempotencyKey key, @RequestBody ChangeCitizenPhone.Command command) {
        return ApiResponse.of(change.execute(user, key, command));
    }
}
