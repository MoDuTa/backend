package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-04 장기 미회수 변경 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LongUnrecoveredChangedPayload {
    private final String bikeNo;

    @JsonProperty("isLongUnrecovered")
    private final boolean longUnrecovered;

    private final long longChangeSeq;
    private final OffsetDateTime changedAt;
}
