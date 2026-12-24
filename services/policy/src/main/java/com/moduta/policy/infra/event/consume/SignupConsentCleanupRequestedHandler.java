package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.policy.application.consent.ClearSignupConsent;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-POL-12 미완료 가입 동의 정리 요청(EV-ACC-01)을 수신한다. */
@Component
@RequiredArgsConstructor
public class SignupConsentCleanupRequestedHandler {
    private static final EventType<Payload> CLEANUP = new EventType<>("EV-ACC-01", 1, Payload.class);
    private final EventProcessor events;
    private final ClearSignupConsent clear;

    record Payload(String userId, String signupRequestId, String flowType, String reason) {}

    @KafkaListener(topics = "central.account.signup-consent-cleanup-requested")
    public void handle(EventEnvelope event) {
        events.process(event, CLEANUP, payload -> {
            if (event.tenantId() != null
                    || !validId(payload.userId())
                    || !validId(payload.signupRequestId())
                    || !("PHONE".equals(payload.flowType()) || "FIRST_LOGIN".equals(payload.flowType()))
                    || !("REJECTED".equals(payload.reason())
                            || "STALE".equals(payload.reason())
                            || "CLEANUP".equals(payload.reason()))) {
                throw new UnreadableEventException("가입 동의 정리 요청 형식이 올바르지 않습니다");
            }
            clear.execute(new ClearSignupConsent.Command(
                    payload.userId(), payload.signupRequestId(), payload.flowType(), payload.reason()));
        });
    }

    private static boolean validId(@Nullable String id) {
        return id != null && !id.isBlank() && id.length() <= 40;
    }
}
