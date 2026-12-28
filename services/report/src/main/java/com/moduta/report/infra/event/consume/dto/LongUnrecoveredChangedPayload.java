package com.moduta.report.infra.event.consume.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** EV-RNT-04 장기 미회수 변경 페이로드. */
public record LongUnrecoveredChangedPayload(
        @Nullable String bikeNo,
        @JsonProperty("isLongUnrecovered") @Nullable Boolean longUnrecovered,
        @Nullable Long longChangeSeq,
        @Nullable OffsetDateTime changedAt) {}
