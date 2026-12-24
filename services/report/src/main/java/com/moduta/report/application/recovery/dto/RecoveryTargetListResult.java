package com.moduta.report.application.recovery.dto;

import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-06 API-RPT-13 회수 필요 신고 목록 페이지 결과. */
@Getter
@Builder
public class RecoveryTargetListResult {

    private final List<RecoveryTargetResult> items;
    private final @Nullable String nextCursor;
    private final int size;
}
