package com.moduta.rental.regional.application.handover.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 요청한 차수의 지금 전환 상태 */
public record HandoverSwitch(
        boolean isSwitched,
        @Nullable OffsetDateTime switchedAt,
        @Nullable OffsetDateTime invalidatedAt) {}
