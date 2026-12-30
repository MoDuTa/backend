package com.moduta.rental.regional.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-14 대여·반납 내역 상세 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetRentalResponse {
    private final String rentalId;
    private final String bikeNo;
    private final @Nullable String userMasked;
    private final String status;
    private final @Nullable String usageStatus;
    private final OffsetDateTime startedAt;
    private final @Nullable OffsetDateTime dueAt;
    private final @Nullable OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final @Nullable String endReason;
    private final int feeRevision;
    private final @Nullable Integer feeAmount;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    @JsonProperty("isLateReturn")
    private final @Nullable Boolean lateReturn;

    @JsonProperty("isFeePending")
    private final boolean feePending;

    private final @Nullable LastLockResponse lastLock;
    /** 기록이 지워졌을 수 있어 알 수 없으면 null이다. */
    private final @Nullable Boolean hasSessionEndEvidence;

    private final @Nullable CorrectionEndResponse correctionEnd;
    private final List<RentalFeeResponse> fees;
    private final List<RentalReportResponse> reports;
}
