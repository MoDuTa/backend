package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.request.RejectCode;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 스캔을 반영한 결과. 같은 스캔이 다시 오면 그대로 돌려주도록 저장한다.
 *
 * @param rejectCode 반영했으면 없다
 * @param usageStatus 지금 이용 상태. 사본에 없는 자전거면 없다
 * @param stationStatus 운영하지 않는 대여소라 거절했을 때만 있다
 */
@Builder
public record ApplyScanResult(
        String scanId,
        @Nullable RejectCode rejectCode,
        @Nullable UsageStatus usageStatus,
        @Nullable String currentStationId,
        @Nullable Boolean isInspection,
        @Nullable Boolean isFirstDock,
        @Nullable String stationStatus) {}
