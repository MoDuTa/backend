package com.moduta.rental.central.infra.event.consume.dto;

import com.moduta.rental.central.domain.history.EndReason;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-03 대여 종료. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RideEndedPayload {
    private @Nullable String rentalId;
    private @Nullable String userId;
    private @Nullable String bikeNo;
    private @Nullable OffsetDateTime startedAt;
    private @Nullable String rentStationId;
    private @Nullable OffsetDateTime dueAt;
    private @Nullable OffsetDateTime endedAt;
    private @Nullable String returnStationId;
    private @Nullable EndReason endReason;
    private @Nullable Boolean isCorrection;
}
