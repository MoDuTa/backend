package com.moduta.fieldops.application.scan.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-07 재배치 QR 스캔 요청 명령. */
public record ScanCommand(
        String driverId,
        String scanId,
        String scanType,
        String bikeNo,
        @Nullable String visitId,
        @Nullable String stationId,
        @Nullable String centerId,
        @Nullable String faultNote,
        @Nullable BigDecimal deviceLatitude,
        @Nullable BigDecimal deviceLongitude,
        boolean isManualPlace,
        OffsetDateTime scannedAt) {}
