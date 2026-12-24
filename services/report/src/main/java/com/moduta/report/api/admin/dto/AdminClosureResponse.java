package com.moduta.report.api.admin.dto;

import com.moduta.report.domain.report.CloseReason;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-05·09 관리자·중앙 MASTER 신고 상세의 종결 결과 응답. */
@Getter
@Builder
public class AdminClosureResponse {

    private final CloseReason closeReason;
    private final OffsetDateTime closedAt;
    private final @Nullable String centerId;
}
