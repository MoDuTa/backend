package com.moduta.notification.application.popup.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-03 알림 저장 및 전송 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WebConnectionResult {
    private final String connectionId;
    private final boolean popupEnabled;
    private final int pollIntervalSeconds;
    private final int idleTimeoutSeconds;
    private final List<Popup> popups;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Popup {
        private final String deliveryId;
        private final String notificationId;
        private final String sourceService;
        private final String kind;
        private final String title;
        private final String body;
        private final String priority;
        private final OffsetDateTime receivedAt;
        private final @Nullable String tenantId;
    }
}
