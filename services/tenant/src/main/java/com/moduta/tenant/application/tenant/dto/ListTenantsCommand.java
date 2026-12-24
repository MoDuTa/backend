package com.moduta.tenant.application.tenant.dto;

import lombok.*;
import org.jspecify.annotations.Nullable;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ListTenantsCommand {
    private final @Nullable String operationStatus;
    private final @Nullable Boolean hasPendingRequest;
    private final @Nullable String keyword;
    private final String after;
    private final int size;
}
