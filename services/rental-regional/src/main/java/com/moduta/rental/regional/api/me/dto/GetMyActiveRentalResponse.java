package com.moduta.rental.regional.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-09 진행 중 대여 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetMyActiveRentalResponse {

    private final String rentalId;
    private final String tenantId;
    private final String bikeNo;
    private final String status;
    private final String usageStatus;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime dueAt;
    private final long remainingSeconds;
    private final @Nullable Integer estimatedOverFee;
    private final @Nullable OffsetDateTime theftConvertAt;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    private final boolean canConfirmReturn;
    private final boolean canReportReturnFailure;
    private final boolean canReportUnlockFailure;
}
