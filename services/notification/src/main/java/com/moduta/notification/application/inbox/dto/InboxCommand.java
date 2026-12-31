package com.moduta.notification.application.inbox.dto;

import com.moduta.common.core.user.UserRole;
import java.time.OffsetDateTime;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-02 내 알림 확인 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class InboxCommand {
    public enum Action {
        LIST,
        COUNT,
        OPEN
    }

    public record InboxKey(OffsetDateTime receivedAt, String notificationId) {}

    private final Action action;
    private final String accountId;
    private final UserRole role;
    private final @Nullable String userTenantId;
    private final @Nullable Long accountStatusVersion;
    private final @Nullable String tenantId;
    private final @Nullable InboxKey after;
    private final int size;
    private final @Nullable String notificationId;
}
