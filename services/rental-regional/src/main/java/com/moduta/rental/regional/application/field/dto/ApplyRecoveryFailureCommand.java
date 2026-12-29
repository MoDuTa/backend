package com.moduta.rental.regional.application.field.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 회수 실패 신고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyRecoveryFailureCommand {
    private final String bikeNo;
    private final String failureReportId;
    private final String taskId;
    private final OffsetDateTime reportedAt;
}
