package com.moduta.notification.api.me.dto;

import com.fasterxml.jackson.annotation.*;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-01 알림 수신 설정 */
public final class AppPreferenceResponse {
    private AppPreferenceResponse() {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Status {
        private final String deviceId;
        private final String choice;
        private final String osPermission;

        @JsonProperty("isRegistered")
        private final boolean registered;

        private final @Nullable String unregisteredReason;
        private final long revision;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Saved {
        private final String deviceId;
        private final String choice;
        private final String osPermission;

        @JsonProperty("isRegistered")
        private final boolean registered;

        private final @Nullable String unregisteredReason;
        private final long revision;

        @JsonProperty("isApplied")
        private final boolean applied;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Registration {
        private final String deviceId;
        private final String choice;
        private final String osPermission;

        @JsonProperty("isRegistered")
        private final boolean registered;

        private final @Nullable String unregisteredReason;
        private final long revision;

        @JsonProperty("isApplied")
        private final boolean applied;

        private final @Nullable OffsetDateTime absoluteExpiresAt;
    }
}
