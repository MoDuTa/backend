package com.moduta.rental.central.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-26 대여·반납 내역 목록(조회 전환 후)의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListPreservedRentalsResponse {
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

    /** 보존본은 모두 끝난 대여라 이용 상태가 없다. */
    public @Nullable String getUsageStatus() {
        return null;
    }
}
