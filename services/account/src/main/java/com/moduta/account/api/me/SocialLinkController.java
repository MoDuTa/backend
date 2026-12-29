package com.moduta.account.api.me;

import static com.moduta.account.application.session.StartSocialAuthorization.Purpose.*;

import com.moduta.account.application.session.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-27 시민 소셜 계정 연결, F-ACC-02 시민 소셜 로그인 A2 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/me/account")
public class SocialLinkController {
    private final StartSocialAuthorization start;
    private final CompleteSocialAuthorization complete;
    private final UnlinkSocialAccount unlink;

    public record Start(String provider) {}

    // API-ACC-22 소셜 연결 시작
    @PostMapping("/social-links/authorizations")
    public ApiResponse<?> link(CurrentUser user, @RequestBody Start request) {
        return ApiResponse.of(start.execute(LINK, request.provider(), user));
    }

    // API-ACC-23 소셜 콜백 완료(연결)
    @PostMapping("/social-links/callbacks")
    public ApiResponse<?> linked(CurrentUser user, @RequestBody CompleteSocialAuthorization.Command request) {
        return ApiResponse.of(complete.execute(LINK, request, user));
    }

    // API-ACC-95 소셜 계정 연결 해제
    @PostMapping("/social-links/unlinks")
    public ApiResponse<?> unlink(CurrentUser user, @RequestBody UnlinkSocialAccount.Command request) {
        return ApiResponse.of(unlink.execute(user, request));
    }

    // API-ACC-24 소셜 인가 시작(탈퇴 재인증)
    @PostMapping("/withdrawal-reauths/authorizations")
    public ApiResponse<?> withdrawal(CurrentUser user, @RequestBody Start request) {
        return ApiResponse.of(start.execute(WITHDRAWAL, request.provider(), user));
    }

    // API-ACC-25 소셜 콜백 완료(탈퇴 재인증)
    @PostMapping("/withdrawal-reauths/callbacks")
    public ApiResponse<?> proof(CurrentUser user, @RequestBody CompleteSocialAuthorization.Command request) {
        return ApiResponse.of(complete.execute(WITHDRAWAL, request, user));
    }
}
