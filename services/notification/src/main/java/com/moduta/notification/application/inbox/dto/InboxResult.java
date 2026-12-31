package com.moduta.notification.application.inbox.dto;

import com.moduta.common.core.response.PageSlice;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-NTF-02 내 알림 확인 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class InboxResult {
    private final @Nullable PageSlice<Item, InboxCommand.InboxKey> page;
    private final long unreadCount;
    private final @Nullable Item item;
    private final boolean firstRead;
    private final @Nullable OffsetDateTime readAt;
    private final @Nullable JsonNode params;
    private final @Nullable String linkStatus;

    public record Item(
            String notificationId,
            String sourceService,
            String kind,
            String title,
            String body,
            OffsetDateTime occurredAt,
            OffsetDateTime receivedAt,
            @Nullable OffsetDateTime readAt,
            @Nullable String tenantId,
            @Nullable String businessId,
            @Nullable String noticeId,
            @Nullable String markReason,
            @Nullable OffsetDateTime markedAt) {
        public boolean isRead() {
            return readAt != null;
        }
    }
}
