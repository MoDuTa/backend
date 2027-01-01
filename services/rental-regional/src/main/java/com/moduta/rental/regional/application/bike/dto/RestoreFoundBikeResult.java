package com.moduta.rental.regional.application.bike.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;

/** 발견 처리한 뒤의 자전거 */
public record RestoreFoundBikeResult(
        String bikeNo, UsageStatus usageStatus, String currentStationId, boolean isLongUnrecovered) {}
