package com.moduta.rental.regional.application.field.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 정비센터 입고 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyCenterIntakeCommand {
    private final String bikeNo;
    private final String intakeId;
    private final String centerId;
    private final OffsetDateTime intakeAt;
}
