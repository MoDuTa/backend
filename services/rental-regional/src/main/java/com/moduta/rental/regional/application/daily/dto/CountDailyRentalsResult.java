package com.moduta.rental.regional.application.daily.dto;

import com.moduta.rental.regional.domain.rental.DailyCount;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 날짜별 종료 대여 건수 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CountDailyRentalsResult {
    private final String tenantId;
    /** 센 시각 */
    private final OffsetDateTime baseAt;

    private final List<DailyCount> items;
    /** 대조 마감 날짜. 마감 전이면 null */
    private final @Nullable LocalDate reconClosedDate;

    public boolean isReconClosed() {
        return reconClosedDate != null;
    }
}
