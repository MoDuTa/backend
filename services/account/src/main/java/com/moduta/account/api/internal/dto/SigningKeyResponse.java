package com.moduta.account.api.internal.dto;

import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SigningKeyResponse {
    private final String keyId;
    private final String algorithm;
    private final String publicKey;
    private final String use;
    private final Instant validFrom;
    private final @Nullable Instant validUntil;
}
