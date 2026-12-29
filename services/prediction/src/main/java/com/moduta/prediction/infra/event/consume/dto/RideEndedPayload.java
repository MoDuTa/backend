package com.moduta.prediction.infra.event.consume.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-03 대여 종료. 쓰는 필드만 둔다. 회원 번호는 읽지 않는다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RideEndedPayload {
    private @Nullable String rentalId;
    private @Nullable String endReason;
    private @Nullable String returnStationId;
    private @Nullable OffsetDateTime endedAt;

    @JsonProperty("isCorrection")
    private @Nullable Boolean correction;
}
