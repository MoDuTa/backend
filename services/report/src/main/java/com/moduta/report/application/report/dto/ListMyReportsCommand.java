package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportType;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-04 내 신고 목록 조회 입력. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class ListMyReportsCommand {

    private final String reporterId;
    private final @Nullable ReportStatus status;
    private final @Nullable ReportType reportType;
    private final @Nullable String cursor;
    private final @Nullable Integer size;
}
