package com.moduta.account.api.publicapi;

import static com.moduta.account.application.session.StartSocialAuthorization.Purpose.LOGIN;

import com.moduta.account.api.publicapi.mapper.PublicLoginApiMapper;
import com.moduta.account.application.session.*;
import com.moduta.common.core.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-ACC-02 시민 소셜 로그인 */
@RestController
@RequiredArgsConstructor
public class SocialLoginController {
    private final StartSocialAuthorization start;
    private final CompleteSocialAuthorization complete;
    private final PublicLoginApiMapper mapper;

    public record Start(String provider) {}

    // API-ACC-05 소셜 인가 시작(로그인)
    @PostMapping("/account/social/login-authorizations")
    public ApiResponse<?> start(@RequestBody Start request) {
        return ApiResponse.of(start.execute(LOGIN, request.provider(), null));
    }

    // API-ACC-06 소셜 콜백 완료(로그인)
    @PostMapping("/account/social/login-callbacks")
    public ApiResponse<?> callback(@RequestBody CompleteSocialAuthorization.Command request) {
        var result = (LoginCitizen.Result) complete.execute(LOGIN, request, null);
        return ApiResponse.of(new CitizenSessionController.Login(
                result.result(),
                result.session() == null ? null : mapper.toResponse(result.session()),
                result.rephoneProof(),
                result.rephoneProofExpiresAt()));
    }
}
