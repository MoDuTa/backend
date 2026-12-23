package com.moduta.account.api.internal.dto;

import java.time.Instant;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SigningKeysResponse {
    private final List<SigningKeyResponse> keys;
    private final Instant issuedAt;
}
