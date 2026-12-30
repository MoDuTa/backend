package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-16 자전거 이용 상태 변경 이력의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListUsageHistoriesResponse {
    private final String historyId;
    private final OffsetDateTime changedAt;
    private final @Nullable String fromStatus;
    private final String toStatus;
    private final @Nullable String toReason;
    private final @Nullable String fromStationId;
    private final @Nullable String toStationId;
    private final String causeType;
    private final @Nullable String causeId;
    private final @Nullable String actorId;
}
