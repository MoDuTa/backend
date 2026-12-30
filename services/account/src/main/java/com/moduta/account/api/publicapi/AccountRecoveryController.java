package com.moduta.account.api.publicapi;

import com.moduta.account.api.publicapi.dto.AccountRecoveryRequest;
import com.moduta.account.application.signup.RecoverCitizenAccount;
import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.*;

/** F-ACC-33 시민 계정 복구(API-ACC-83) */
@RestController
@RequiredArgsConstructor
public class AccountRecoveryController {
    private final RecoverCitizenAccount recovery;

    @PostMapping("/account/recoveries")
    public ApiResponse<RecoverCitizenAccount.Result> recover(
            @RequestHeader(value = ModutaHeaders.IDEMPOTENCY_KEY, required = false) @Nullable String key,
            @RequestBody AccountRecoveryRequest request) {
        return ApiResponse.of(recovery.execute(key, request.command()));
    }
}
