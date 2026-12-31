package com.moduta.settlement.application.anomaly.dto;

import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SET-06 이상 건 조회. 이상 건을 고르는 조건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAnomaliesCommand {
    private final @Nullable String tenantId;

    /** 형식({@code YYYY-MM})을 확인한 정산월 */
    private final @Nullable String settlementMonth;

    private final @Nullable AnomalyTarget targetType;
    private final @Nullable AnomalyReason reason;
    private final @Nullable String targetId;
    private final @Nullable String cursor;
    private final int size;
}
