package com.moduta.station.application.station.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 지점별 재고 상태와 마지막으로 확인한 시각. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationInventoryResult {
    private final String status;
    private final @Nullable Integer availableCount;
    private final @Nullable OffsetDateTime stockChangedAt;
    private final @Nullable OffsetDateTime appliedAt;
}
