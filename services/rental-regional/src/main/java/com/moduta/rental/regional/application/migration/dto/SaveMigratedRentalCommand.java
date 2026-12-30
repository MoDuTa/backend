package com.moduta.rental.regional.application.migration.dto;

import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.request.ContentHash;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 이관 대여 저장 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SaveMigratedRentalCommand {
    private final String reflectRequestId;
    private final String userId;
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

    /** 내용의 해시(ERD 3.34). 같은 원본이 다른 번호로 올 수 있어 반영 요청 번호는 넣지 않는다. */
    public String contentHash() {
        return ContentHash.of(
                userId,
                legacyOrgId,
                legacyRentalId,
                bikeNo,
                rentStationId,
                returnStationId,
                startedAt,
                endedAt,
                endReason,
                legacyFee,
                legacyFeeUnit);
    }
}
