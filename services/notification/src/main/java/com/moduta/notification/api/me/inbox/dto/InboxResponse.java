package com.moduta.notification.api.me.inbox.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-NTF-02 내 알림 확인 */
public final class InboxResponse {
    private InboxResponse() {}

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Summary {
        private final String notificationId;
        private final String sourceService;
        private final String kind;
        private final String title;
        private final String body;
        private final OffsetDateTime occurredAt;
        private final OffsetDateTime receivedAt;
        private final @Nullable String tenantId;
        private final @Nullable String businessId;
        private final @Nullable String noticeId;
        private final @Nullable String markReason;
        private final @Nullable OffsetDateTime markedAt;
        private final @Nullable OffsetDateTime readAt;

        @JsonProperty("isRead")
        private final boolean read;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Count {
        private final long unreadCount;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Opened {
        private final String notificationId;
        private final String sourceService;
        private final String kind;
        private final String title;
        private final String body;
        private final OffsetDateTime occurredAt;
        private final OffsetDateTime receivedAt;
        private final @Nullable String tenantId;
        private final @Nullable String businessId;
        private final @Nullable String noticeId;
        private final @Nullable String markReason;
        private final OffsetDateTime readAt;

        @JsonProperty("isFirstRead")
        private final boolean firstRead;

        private final long unreadCount;
        private final JsonNode params;
        private final String linkStatus;
    }
}
