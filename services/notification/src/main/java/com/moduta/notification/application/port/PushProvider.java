package com.moduta.notification.application.port;

import java.time.Duration;
import java.time.Instant;

/** F-NTF-03 알림 저장 및 전송. 제공사 응답 원문을 보관하지 않는다. */
public interface PushProvider {
    Sender prepare();

    interface Sender {
        Result send(String token, String notificationId, Instant deadline);
    }

    enum Outcome {
        EXPIRED,
        ACCEPTED,
        TOKEN_INVALID,
        REJECTED,
        QUOTA_EXCEEDED,
        UNAVAILABLE,
        UNKNOWN
    }

    enum AuthFailure {
        NONE,
        COMMON,
        THIRD_PARTY,
        UNCLASSIFIED
    }

    record Result(Outcome outcome, Duration retryAfter, AuthFailure authFailure) {
        public Result(Outcome outcome, Duration retryAfter) {
            this(outcome, retryAfter, AuthFailure.NONE);
        }

        public Result(Outcome outcome) {
            this(outcome, Duration.ZERO);
        }
    }
}
