package com.moduta.account.api.publicapi.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class LoginAdminResponse {
    private final String accessToken;
    private final String refreshToken;
    private final Instant accessExpiresAt;
    private final Instant sessionAbsoluteExpiresAt;
    private final String sessionType;
    private final String roleCode;
    private final @Nullable String tenantId;

    @JsonProperty("isChangeRequired")
    private final boolean changeRequired;

    @JsonProperty("isReadyPending")
    private final boolean readyPending;
}
