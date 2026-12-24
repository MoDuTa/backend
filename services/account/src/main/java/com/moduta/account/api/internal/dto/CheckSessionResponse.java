package com.moduta.account.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckSessionResponse {
    private final String result;
    private final @Nullable String blockReason;
    private final String accountId;
    private final @Nullable String roleCode;
    private final @Nullable String tenantId;
    private final @Nullable String accountStatus;
    private final @Nullable String sessionId;
    private final @Nullable Long sessionVersion;
    private final @Nullable String sessionType;

    @JsonProperty("isLogoutOnly")
    private final @Nullable Boolean isLogoutOnly;

    private final @Nullable Instant sessionAbsoluteExpiresAt;
    private final @Nullable Long loginStateVersion;
    private final @Nullable Long recordNo;
}
