package com.moduta.notification.application.port;

import java.time.Duration;

/** F-NTF-03 알림 저장 및 전송. 제공사 응답 원문을 보관하지 않는다. */
public interface PushProvider {
    Sender prepare();

    interface Sender {
        Result send(String token, String notificationId);
    }

    enum Outcome {
        ACCEPTED,
        TOKEN_INVALID,
        REJECTED,
        QUOTA_EXCEEDED,
        UNAVAILABLE,
        UNKNOWN
    }

    record Result(Outcome outcome, Duration retryAfter) {
        public Result(Outcome outcome) {
            this(outcome, Duration.ZERO);
        }
    }
}
