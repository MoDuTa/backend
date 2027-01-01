package com.moduta.rental.regional.application.report.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 시민의 고장 신고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyBreakdownReportCommand {
    private final String bikeNo;
    private final String reportId;

    /** 고장 세부 유형. report의 값 그대로다 */
    private final String faultType;

    private final OffsetDateTime reportedAt;
}
