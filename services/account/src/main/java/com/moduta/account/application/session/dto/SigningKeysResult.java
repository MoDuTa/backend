package com.moduta.account.application.session.dto;

import java.time.Instant;
import java.util.List;
import lombok.*;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class SigningKeysResult {
    private final List<SigningKeyResult> keys;
    private final Instant issuedAt;
}
