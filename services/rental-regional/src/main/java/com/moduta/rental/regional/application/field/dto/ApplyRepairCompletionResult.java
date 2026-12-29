package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 센터 정비 완료를 반영한 결과.
 *
 * @param rejectCode 반영했으면 없다
 * @param isRetryable 저장하지 않은 거절이라 같은 정비 번호로 다시 부르면 새로 판정하는지
 * @param copyBikeVersion 사본의 자전거 버전. 사본에 없는 자전거면 없다
 */
public record ApplyRepairCompletionResult(
        String repairNo,
        @Nullable RejectCode rejectCode,
        boolean isRetryable,
        @Nullable UsageStatus usageStatus,
        @Nullable Long copyBikeVersion) {}
