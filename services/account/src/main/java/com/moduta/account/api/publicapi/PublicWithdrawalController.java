package com.moduta.account.api.publicapi;

import com.moduta.account.application.withdrawal.FindWithdrawalResult;
import com.moduta.common.core.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-10 탈퇴 결과 조회 */
@RestController
@RequiredArgsConstructor
public class PublicWithdrawalController {
    private final FindWithdrawalResult find;

    public record Request(String receipt) {
        @Override
        public String toString() {
            return "Receipt[redacted]";
        }
    }

    // API-ACC-15 탈퇴 결과 조회
    @PostMapping("/account/withdrawal-results")
    public ApiResponse<?> result(@RequestBody Request request) {
        return ApiResponse.of(find.execute(request.receipt()));
    }
}
