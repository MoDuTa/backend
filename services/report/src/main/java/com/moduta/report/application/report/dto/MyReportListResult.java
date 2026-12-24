package com.moduta.report.application.report.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-04 내 신고 목록 페이지 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MyReportListResult {

    private final List<MyReportSummaryResult> items;
    private final @Nullable String nextCursor;
    private final int size;
}
