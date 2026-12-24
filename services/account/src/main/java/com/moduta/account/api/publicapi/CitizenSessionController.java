package com.moduta.account.api.publicapi;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.api.publicapi.mapper.PublicLoginApiMapper;
import com.moduta.account.application.session.*;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** F-ACC-03 로그인, F-ACC-04 토큰 재발급, F-ACC-05 로그아웃, F-ACC-07 비밀번호 변경 */
@RestController
@RequiredArgsConstructor
public class CitizenSessionController {
    private final LoginCitizen login;
    private final SessionTokens tokens;
    private final LogoutSession logout;
    private final ChangePassword password;
    private final PublicLoginApiMapper mapper;

    public record Refresh(String refreshToken) {
        @Override
        public String toString() {
            return "Refresh[redacted]";
        }
    }

    public record Login(
            String result,
            @Nullable Object session,
            @Nullable String rephoneProof,
            @Nullable Instant rephoneProofExpiresAt) {
        @Override
        public String toString() {
            return result;
        }
    }

    public record Change(String result, @Nullable Object session) {}

    @PostMapping("/account/logins/citizen")
    public ApiResponse<?> login(@RequestBody LoginCitizen.Command c) {
        var result = login.execute(c);
        return ApiResponse.of(new Login(
                result.result(),
                result.session() == null ? null : mapper.toResponse(result.session()),
                result.rephoneProof(),
                result.rephoneProofExpiresAt()));
    }

    @PostMapping("/account/token-refreshes")
    public ApiResponse<?> refresh(@RequestBody Refresh c) {
        return ApiResponse.of(tokens.execute(c.refreshToken()));
    }

    @PostMapping("/account/logouts")
    public ApiResponse<?> logout(@RequestBody LogoutSession.Logout c) {
        return ApiResponse.of(Map.of("result", logout.execute(c)));
    }

    @PutMapping("/me/account/password")
    public ApiResponse<?> change(CurrentUser user, @RequestBody ChangePassword.Command c) {
        var result = password.execute(user, c);
        return ApiResponse.of(
                new Change(result.result(), result.session() == null ? null : mapper.toResponse(result.session())));
    }
}
