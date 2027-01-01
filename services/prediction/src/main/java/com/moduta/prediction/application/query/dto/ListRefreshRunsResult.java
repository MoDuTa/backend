package com.moduta.prediction.application.query.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 갱신 기록의 한 쪽
 *
 * @param runs 최근 회차부터
 * @param nextCursor 다음 쪽이 없으면 null
 */
public record ListRefreshRunsResult(
        List<RefreshRunResult> runs, @Nullable String nextCursor, int size) {}
