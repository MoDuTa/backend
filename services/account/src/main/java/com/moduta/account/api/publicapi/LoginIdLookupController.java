package com.moduta.account.api.publicapi;

import com.moduta.account.application.signup.*;
import com.moduta.common.core.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

/** F-ACC-06 시민 비밀번호 재설정, F-ACC-36 시민 아이디 찾기 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/account")
public class LoginIdLookupController {
    private final StartLoginIdLookup start;
    private final StartPasswordReset startReset;
    private final ResetCitizenPassword reset;
    private final CheckLookupPhone check;
    private final FindLoginId lookup;

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public record Challenge(
            String verificationId,
            String receiver,
            String message,
            OffsetDateTime expiresAt,
            OffsetDateTime resendAvailableAt) {
        @Override
        public String toString() {
            return "Challenge[redacted]";
        }
    }

    public record Checked(String result, OffsetDateTime expiresAt) {}

    public record Start(String phone) {
        @Override
        public String toString() {
            return "Start[redacted]";
        }
    }

    public record Check(String verificationId, @Nullable String flowId) {
        @Override
        public String toString() {
            return "Check[redacted]";
        }
    }

    @PostMapping("/login-id-lookups/challenges")
    public ApiResponse<?> challenge(@RequestBody Start c, HttpServletResponse response) {
        return issue(() -> start.execute(c.phone()), response);
    }

    // API-ACC-13 재설정 문자 확인 시작
    @PostMapping("/password-resets/challenges")
    public ApiResponse<?> resetChallenge(@RequestBody Start c, HttpServletResponse response) {
        return issue(() -> startReset.execute(c.phone()), response);
    }

    // API-ACC-14 비밀번호 재설정
    @PostMapping("/password-resets")
    public ApiResponse<?> reset(@RequestBody ResetCitizenPassword.Command c) {
        return ApiResponse.of(reset.execute(c));
    }

    private ApiResponse<?> issue(
            java.util.function.Supplier<StartPhoneChallenge.Challenge> issue, HttpServletResponse response) {
        try {
            var challenge = issue.get();
            return ApiResponse.of(new Challenge(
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

    // API-ACC-81 문자 확인
    @PostMapping("/phone-verifications/checks")
    public ApiResponse<?> verify(@RequestBody Check c) {
        var checked = check.execute(c.verificationId(), c.flowId());
        return ApiResponse.of(
                new Checked(checked.result(), checked.expiresAt().atZone(SEOUL).toOffsetDateTime()));
    }

    @PostMapping("/login-id-lookups")
    public ApiResponse<?> find(@RequestBody FindLoginId.Command c) {
        return ApiResponse.of(lookup.execute(c));
    }
}
