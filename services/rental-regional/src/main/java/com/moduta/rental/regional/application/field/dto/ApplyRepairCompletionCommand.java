package com.moduta.rental.regional.application.field.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 센터 정비 완료 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ApplyRepairCompletionCommand {
    private final String bikeNo;
    private final String repairNo;
    private final long bikeVersion;
}
