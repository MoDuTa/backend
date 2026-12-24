package com.moduta.report.application.closure.dto;

import java.time.Instant;
import java.util.UUID;
import lombok.Builder;
import lombok.Getter;

/** F-RPT-07 EV-FOP-02 정비센터 입고 완료 반영 입력. */
@Getter
@Builder
public class ApplyIntakeCompletedCommand {

    private final UUID sourceEventId;
    private final String intakeId;
    private final String bikeNo;
    private final String centerId;
    private final Instant completedAt;
}
