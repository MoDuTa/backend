package com.moduta.rental.regional.application.bike.dto;

import com.moduta.rental.regional.domain.bike.UsageHistory;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 이용 상태 변경 이력의 한 쪽 */
public record ListUsageHistoriesResult(
        List<UsageHistory> items, @Nullable String nextCursor, int size) {}
