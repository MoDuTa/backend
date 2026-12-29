package com.moduta.prediction.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-FOP-01 재배치 작업 완료 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RelocationCompletedPayload {
    private @Nullable String tenantId;
    private @Nullable String visitId;
    private @Nullable String stationId;
    private @Nullable OffsetDateTime completedAt;
    private @Nullable Integer deployedQty;
    private @Nullable Integer collectedQty;
}
