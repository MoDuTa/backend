package com.moduta.report.application.closure.dto;

import java.time.Instant;
import java.util.UUID;
import lombok.Builder;
import lombok.Getter;

/** F-RPT-07 EV-RNT-04 장기 미회수 변경 반영 입력. */
@Getter
@Builder
public class ApplyLongUnrecoveredChangedCommand {

    private final UUID sourceEventId;
    private final String bikeNo;
    private final boolean longUnrecovered;
    private final long longChangeSeq;
    private final Instant changedAt;
}
