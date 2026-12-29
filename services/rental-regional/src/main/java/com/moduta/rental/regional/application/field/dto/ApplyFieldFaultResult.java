package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 작업 중 고장 발견을 반영한 결과.
 *
 * @param rejectCode 반영했으면 없다
 * @param setSeq 점검 지정 순번. 거절이면 없다
 */
public record ApplyFieldFaultResult(
        String scanId,
        @Nullable RejectCode rejectCode,
        @Nullable Long setSeq) {}
