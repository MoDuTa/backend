package com.moduta.account.application.session.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckSessionResult {
    private final String result;
    private final @Nullable String blockReason;
    private final String accountId;
    private final @Nullable String roleCode;
    private final @Nullable String tenantId;
    private final @Nullable String accountStatus;
    private final @Nullable String sessionId;
    private final @Nullable Long sessionVersion;
    private final @Nullable String sessionType;
    private final @Nullable Boolean isLogoutOnly;
    private final @Nullable Instant sessionAbsoluteExpiresAt;
    private final @Nullable Long loginStateVersion;
    private final @Nullable Long recordNo;
}
