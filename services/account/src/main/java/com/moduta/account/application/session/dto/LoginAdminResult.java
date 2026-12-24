package com.moduta.account.application.session.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginAdminResult {
    private final String accessToken;
    private final String refreshToken;
    private final Instant accessExpiresAt;
    private final Instant sessionAbsoluteExpiresAt;
    private final String sessionType;
    private final String roleCode;
    private final @Nullable String tenantId;
    private final boolean changeRequired;
    private final boolean readyPending;
}
