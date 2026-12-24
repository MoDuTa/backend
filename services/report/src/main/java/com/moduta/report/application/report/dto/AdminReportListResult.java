package com.moduta.report.application.report.dto;

import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 목록 페이지 결과. */
@Getter
@Builder
public class AdminReportListResult {

    private final List<AdminReportSummaryResult> items;
    private final @Nullable String nextCursor;
    private final int size;
}
