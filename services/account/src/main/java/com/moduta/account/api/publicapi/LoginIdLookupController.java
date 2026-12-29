package com.moduta.account.api.publicapi;

import com.moduta.account.application.signup.*;
import com.moduta.common.core.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

/** F-ACC-36 시민 아이디 찾기 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/account")
public class LoginIdLookupController {
    private final StartLoginIdLookup start;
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
        try {
            var challenge = start.execute(c.phone());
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
