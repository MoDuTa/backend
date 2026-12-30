package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 처리 전 신고를 지금 보정하면 적용될 종료 시각과 근거 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CorrectionEndResponse {
    private final String basis;
    private final @Nullable OffsetDateTime endedAt;
    private final @Nullable OffsetDateTime lastUnlockedAt;
}
