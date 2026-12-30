package com.moduta.account.application.signup;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-ACC-06 시민 비밀번호 재설정, F-ACC-27 시민 소셜 계정 연결·해제, F-ACC-29 이관 회원 연결, F-ACC-34 복구 코드 재발급 시 본인 보안 알림(EV-ACC-11) */
@Component
@RequiredArgsConstructor
public class AccountSecurityNotice {
    private final Outbox outbox;

    record Alert(
            String alertType,
            String targetUserId,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    public void notifyOwner(String user, String request, Instant now, String action) {
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-11", 1, Alert.class),
                        "account-security-changed",
                        request,
                        new Alert(
                                "ACCOUNT_SECURITY",
                                user,
                                now,
                                now.plusSeconds(86400),
                                "NORMAL",
                                request,
                                request,
                                Map.of("action", action)))
                .withOccurredAt(now));
    }
}
