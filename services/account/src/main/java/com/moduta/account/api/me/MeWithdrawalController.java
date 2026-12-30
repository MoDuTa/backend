package com.moduta.account.api.me;

import com.moduta.account.application.withdrawal.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-09 시민 회원 탈퇴 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/me/account")
public class MeWithdrawalController {
    private final IssueWithdrawalReceipt issue;
    private final ApplyWithdrawal apply;

    // API-ACC-76 탈퇴 결과 확인 증표 사전 발급
    @PostMapping("/withdrawal-receipts")
    public ApiResponse<?> issue(CurrentUser user) {
        return ApiResponse.of(issue.execute(user));
    }

    // API-ACC-26 탈퇴 신청
    @PostMapping("/withdrawals")
    public ApiResponse<?> apply(CurrentUser user, @RequestBody ApplyWithdrawal.Command command) {
        return ApiResponse.of(apply.execute(user, command));
    }
}
