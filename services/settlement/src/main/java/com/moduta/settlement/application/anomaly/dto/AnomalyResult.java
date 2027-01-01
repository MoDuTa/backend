package com.moduta.settlement.application.anomaly.dto;

import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.anomaly.AnomalyTarget;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** F-SET-06 이상 건 조회. 이상 건 하나 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class AnomalyResult {
    private final AnomalyTarget targetType;
    private final String targetId;
    private final AnomalyReason reason;
    private final @Nullable String paymentId;
    private final @Nullable String paymentItemId;
    private final @Nullable String tenantId;
    private final @Nullable LocalDate settlementMonth;
    private final RecordSource source;
    private final OffsetDateTime firstSeenAt;
    private final OffsetDateTime lastSeenAt;
    private final int seenCount;

    /** 받은 값 그대로 */
    private final JsonNode received;
}
