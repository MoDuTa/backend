package com.moduta.account.api.publicapi;

import com.moduta.account.application.signup.StartPhoneChallenge;
import com.moduta.account.application.signup.StartPhoneVerification;
import com.moduta.common.core.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

/** F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구 */
@RestController
@RequiredArgsConstructor
public class PhoneVerificationController {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final StartPhoneVerification start;

    // API-ACC-80 인증 시작
    @PostMapping("/account/phone-verifications")
    public ApiResponse<LoginIdLookupController.Challenge> start(
            @RequestBody StartPhoneVerification.Command command, HttpServletResponse response) {
        try {
            var challenge = start.execute(command);
            return ApiResponse.of(new LoginIdLookupController.Challenge(
                    challenge.verificationId(),
                    challenge.receiver(),
                    challenge.message(),
                    challenge.expiresAt().atZone(SEOUL).toOffsetDateTime(),
                    challenge.resendAvailableAt().atZone(SEOUL).toOffsetDateTime()));
        } catch (StartPhoneChallenge.ResendLimitedException e) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()));
            throw e;
        }
    }
}
