package com.moduta.rental.regional.api.admin.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여·반납 내역 상세의 신고와 처리 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalReportResponse {
    private final String reportId;
    private final String reportType;
    private final OffsetDateTime reportedAt;
    private final String status;
    private final @Nullable String resolution;
    private final @Nullable OffsetDateTime resolvedAt;
}
