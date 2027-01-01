package com.moduta.notification.application.popup.dto;

import com.moduta.common.core.user.UserRole;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-03 알림 저장 및 전송. 새 접속 등록 때만 접속 번호가 없다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WebConnectionCommand {
    private final @Nullable String connectionId;
    private final String accountId;
    private final UserRole role;
    private final @Nullable String tenantId;
    private final @Nullable String sessionId;
    private final @Nullable Long loginStateVersion;
}
