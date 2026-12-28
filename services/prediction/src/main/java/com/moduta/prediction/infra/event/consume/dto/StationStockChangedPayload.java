package com.moduta.prediction.infra.event.consume.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-05 대여소별 재고 변경 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationStockChangedPayload {
    private @Nullable String stationId;
    private @Nullable Integer availableCount;
    private @Nullable Long stockSeq;
    private @Nullable OffsetDateTime changedAt;

    @JsonProperty("isResend")
    private @Nullable Boolean resend;
}
