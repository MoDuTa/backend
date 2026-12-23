package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-RNT-05 대여소별 재고 변경 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationStockChangedPayload {
    private final String stationId;
    private final int availableCount;
    private final long stockSeq;
    private final OffsetDateTime changedAt;

    @JsonProperty("isResend")
    private final boolean resend;
}
