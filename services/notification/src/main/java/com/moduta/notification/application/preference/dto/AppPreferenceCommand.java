package com.moduta.notification.application.preference.dto;

import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-01 알림 수신 설정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AppPreferenceCommand {
    public enum Action {
        VIEW,
        SAVE,
        REGISTER
    }

    private final Action action;
    private final String accountId;
    private final @Nullable String sessionId;
    private final @Nullable OffsetDateTime expiresAt;
    private final String deviceId;
    private final @Nullable String choice;
    private final @Nullable String osPermission;
    private final @Nullable String pushToken;
    private final long revision;
}
