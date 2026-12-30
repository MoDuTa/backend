package com.moduta.account.api.publicapi;

import com.moduta.account.application.signup.*;
import com.moduta.common.core.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

/** F-ACC-30 이관 회원 첫 로그인 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/account/first-logins")
public class FirstLoginController {
    private final StartFirstLogin start;
    private final VerifyFirstLogin verify;
    private final SubmitFirstLoginConsent consent;
    private final CompleteFirstLogin complete;

    // API-ACC-16 첫 로그인 문자 확인 시작
    @PostMapping("/challenges")
    public ApiResponse<?> start(@RequestBody LoginIdLookupController.Start command, HttpServletResponse response) {
        try {
            return ApiResponse.of(start.execute(command.phone()));
        } catch (StartPhoneChallenge.ResendLimitedException e) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()));
            throw e;
        }
    }
    // API-ACC-17 첫 로그인용 번호 인증·이름·생년월일 대조
    @PostMapping("/verifications")
    public ApiResponse<?> verify(@RequestBody VerifyFirstLogin.Command command) {
        return ApiResponse.of(verify.execute(command));
    }
    // API-ACC-18 첫 로그인 동의 제출·재개
    @PostMapping("/consents")
    public ApiResponse<?> consent(@RequestBody SubmitFirstLoginConsent.Command command) {
        return ApiResponse.of(consent.execute(command));
    }
    // API-ACC-19 첫 로그인 아이디·비밀번호 설정
    @PostMapping("/completions")
    public ApiResponse<?> complete(@RequestBody CompleteFirstLogin.Command command) {
        return ApiResponse.of(complete.execute(command));
    }
}
