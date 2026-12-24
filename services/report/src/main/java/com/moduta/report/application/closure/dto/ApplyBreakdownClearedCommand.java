package com.moduta.report.application.closure.dto;

import java.time.Instant;
import java.util.UUID;
import lombok.Builder;
import lombok.Getter;

/** F-RPT-07 EV-BIK-03 고장 신고 사유 해제 반영 입력. */
@Getter
@Builder
public class ApplyBreakdownClearedCommand {

    private final UUID sourceEventId;
    private final String bikeNo;
    private final Instant submittedAt;
}
