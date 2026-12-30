package com.moduta.rental.central.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-27 대여·반납 내역 상세(조회 전환 후) 응답. 중앙에 보존하지 않는 항목은 늘 null이다(D-RNT-59). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetPreservedRentalResponse {
    private final String rentalId;
    private final String bikeNo;
    private final @Nullable String userMasked;
    private final String status;
    private final OffsetDateTime startedAt;
    private final @Nullable OffsetDateTime dueAt;
    private final OffsetDateTime endedAt;
    private final String rentStationId;
    private final @Nullable String returnStationId;
    private final String endReason;
    private final int feeRevision;
    private final @Nullable Integer feeAmount;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    @JsonProperty("isLateReturn")
    private final @Nullable Boolean lateReturn;

    @JsonProperty("isFeePending")
    private final boolean feePending;

    private final List<RentalFeeResponse> fees;
    private final List<RentalReportResponse> reports;
    private final @Nullable String rentStationName;
    private final @Nullable String returnStationName;

    /** 보존본은 모두 끝난 대여라 이용 상태가 없다. */
    public @Nullable String getUsageStatus() {
        return null;
    }

    public @Nullable Object getLastLock() {
        return null;
    }

    public @Nullable Boolean getHasSessionEndEvidence() {
        return null;
    }

    public @Nullable Object getCorrectionEnd() {
        return null;
    }
}
