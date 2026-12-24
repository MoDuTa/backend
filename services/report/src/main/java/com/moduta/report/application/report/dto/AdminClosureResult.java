package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.CloseReason;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 상세의 종결 결과. */
@Getter
@Builder
public class AdminClosureResult {

    private final CloseReason closeReason;
    private final Instant closedAt;
    private final @Nullable String centerId;
}
