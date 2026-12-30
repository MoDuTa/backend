package com.moduta.rental.regional.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 이용 내역 상세의 신고와 처리 결과. 내부 메모는 주지 않는다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RideReportResponse {
    private final String reportId;
    private final String reportType;
    private final OffsetDateTime reportedAt;
    private final String status;
    private final @Nullable String resolution;
    private final @Nullable OffsetDateTime resolvedAt;
}
