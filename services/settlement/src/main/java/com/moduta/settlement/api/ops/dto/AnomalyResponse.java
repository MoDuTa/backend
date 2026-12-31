package com.moduta.settlement.api.ops.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-SET-04 이상 건 목록의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AnomalyResponse {
    private final String targetType;
    private final String targetId;
    private final String reason;
    private final @Nullable String paymentId;
    private final @Nullable String paymentItemId;
    private final @Nullable String tenantId;
    private final @Nullable String settlementMonth;
    private final String source;
    private final OffsetDateTime firstSeenAt;
    private final OffsetDateTime lastSeenAt;
    private final int seenCount;
    private final JsonNode received;
}
