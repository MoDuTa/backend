package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-13 대여·반납 내역 목록의 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListRentalsResponse {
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
}
