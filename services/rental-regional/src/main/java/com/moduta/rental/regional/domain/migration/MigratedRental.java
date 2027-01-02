package com.moduta.rental.regional.domain.migration;

import com.moduta.rental.regional.domain.rental.EndReason;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 저장한 이관 대여(ERD 3.33) */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MigratedRental {
    private final String historyId;
    /** 탈퇴가 확정되면 지워진다 */
    private final @Nullable String userId;

    private final String legacyOrgId;
    private final String legacyRentalId;
    private final String bikeNo;
    private final String rentStationId;
    private final String returnStationId;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final EndReason endReason;
    private final @Nullable Integer legacyFee;
    private final @Nullable String legacyFeeUnit;
    private final String contentHash;
    private final OffsetDateTime savedAt;
}
