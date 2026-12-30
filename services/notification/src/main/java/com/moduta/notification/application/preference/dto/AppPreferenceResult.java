package com.moduta.notification.application.preference.dto;

import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-01 알림 수신 설정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AppPreferenceResult {
    private final String deviceId;
    private final String choice;
    private final String osPermission;
    private final boolean registered;
    private final @Nullable String unregisteredReason;
    private final long revision;
    private final boolean applied;
    private final @Nullable OffsetDateTime absoluteExpiresAt;
}
