package com.moduta.rental.regional.application.daily.dto;

import com.moduta.rental.regional.domain.rental.DailyRental;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 날짜별 대여 목록의 한 쪽 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListDailyRentalsResult {
    private final String tenantId;
    /** 그 날의 전체 건수 */
    private final int totalCount;

    private final List<DailyRental> items;
    /** 대조 마감 날짜. 마감 전이면 null */
    private final @Nullable LocalDate reconClosedDate;

    private final @Nullable String nextCursor;
    private final int size;

    public boolean isReconClosed() {
        return reconClosedDate != null;
    }
}
