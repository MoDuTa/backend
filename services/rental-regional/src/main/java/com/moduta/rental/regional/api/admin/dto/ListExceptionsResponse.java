package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-18 관리자 예외 목록의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListExceptionsResponse {
    private final String kind;
    private final String exceptionId;
    private final @Nullable String anomalyType;
    private final @Nullable String bikeNo;
    private final @Nullable String stationId;
    private final @Nullable String relatedId;
    private final @Nullable Map<String, Object> evidence;
    private final String status;
    private final OffsetDateTime occurredAt;
    private final @Nullable String closedBy;
    private final @Nullable OffsetDateTime closedAt;
    private final String nextAction;
}
