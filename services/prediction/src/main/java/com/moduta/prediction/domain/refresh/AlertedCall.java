package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 운영 경보에 담을 호출 하나(API 명세서 4.4).
 *
 * @param reason 실패 사유. 복구면 null
 * @param lastSuccessBaseAt 그 API가 마지막으로 성공한 기준 시각. 복구면 이번 회차다
 * @param firstFailedBaseAt 그 API가 처음 실패한 기준 시각
 */
public record AlertedCall(
        ApiType api,
        CallAlert alert,
        @Nullable String reason,
        @Nullable OffsetDateTime lastSuccessBaseAt,
        @Nullable OffsetDateTime firstFailedBaseAt) {}
