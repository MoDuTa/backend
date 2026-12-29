package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 정비센터 입고를 반영한 결과.
 *
 * @param rejectCode 반영했으면 없다
 */
public record ApplyCenterIntakeResult(
        String intakeId,
        @Nullable RejectCode rejectCode,
        @Nullable UsageStatus usageStatus) {}
