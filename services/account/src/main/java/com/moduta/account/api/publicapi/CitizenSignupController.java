package com.moduta.account.api.publicapi;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.signup.*;
import com.moduta.common.core.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-ACC-01 시민 전화번호 회원가입 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/account/signups")
public class CitizenSignupController {
    private final PhoneVerification phones;
    private final StartPhoneChallenge start;
    private final CheckSignupPhone availability;
    private final SignupCitizen signup;

    public record Request(String phone, @Nullable String verificationId) {
        @Override
        public String toString() {
            return "Phone[redacted]";
        }
    }

    @PostMapping("/phone-checks")
    public ApiResponse<?> check(@RequestBody Request c) {
        availability.execute(c.phone());
        return ApiResponse.of(Map.of("result", "AVAILABLE"));
    }

    @PostMapping("/phone-challenges")
    public ApiResponse<?> challenge(@RequestBody Request c, HttpServletResponse response) {
        try {
            return ApiResponse.of(start.execute(c.phone()));
        } catch (StartPhoneChallenge.ResendLimitedException e) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()));
            throw e;
        }
    }

    @PostMapping("/phone-verifications")
    public ApiResponse<?> verify(@RequestBody Request c) {
        if (c.verificationId() == null) throw ACC_INVALID_REQUEST.failure();
        return ApiResponse.of(phones.execute(c.phone(), c.verificationId()));
    }

    @PostMapping("/phone")
    public ApiResponse<?> register(@RequestBody SignupCitizen.Command c) {
        return ApiResponse.of(signup.execute(c));
    }
}
