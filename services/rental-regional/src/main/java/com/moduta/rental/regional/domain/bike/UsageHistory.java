package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 이용 상태 변경 이력 한 건(ERD 3.13) */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UsageHistory {
    private final long historyId;
    private final OffsetDateTime changedAt;
    /** 자전거를 처음 등록한 행이면 없다 */
    private final @Nullable UsageStatus fromStatus;

    private final UsageStatus toStatus;
    private final @Nullable UnrecoveredReason toReason;
    private final @Nullable String fromStationId;
    private final @Nullable String toStationId;
    /** API-RNT-16의 causeType. 계기가 늘 때마다 바꾸지 않도록 저장한 값 그대로 둔다 */
    private final String causeType;

    private final @Nullable String causeId;
    private final @Nullable String actorId;
}
