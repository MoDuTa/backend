package com.moduta.rental.central.infra.event.consume.dto;

import com.moduta.rental.central.domain.history.EndReason;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-12 이관 대여 저장 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MigratedRideSavedPayload {
    private @Nullable String historyId;
    private @Nullable String userId;
    private @Nullable String bikeNo;
    private @Nullable String rentStationId;
    private @Nullable String returnStationId;
    private @Nullable OffsetDateTime startedAt;
    private @Nullable OffsetDateTime endedAt;
    private @Nullable EndReason endReason;
    private @Nullable Integer legacyFee;
    private @Nullable String legacyFeeUnit;
}
