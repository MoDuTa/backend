package com.moduta.fieldops.application.scan.dto;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-07 재배치 QR 스캔 공통 결과. */
public record ScanResult(
        String scanId,
        String scanType,
        String bikeNo,
        String status,
        @Nullable String failCode,
        @Nullable String rentalStationStatus,
        @Nullable String loadType,
        boolean isInspection,
        boolean isReclassified,
        @Nullable String visitId,
        @Nullable String visitStatus,
        @Nullable String intakeId,
        int normalLoad,
        int brokenLoad,
        int extraCapacity,
        @Nullable OffsetDateTime settledAt) {}
