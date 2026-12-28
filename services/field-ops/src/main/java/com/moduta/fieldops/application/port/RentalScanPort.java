package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-07·11 지역 rental 현장 작업 반영(API-RNT-34·37) 포트. */
public interface RentalScanPort {
    /** API-RNT-34 스캔 반영을 호출한다. 무응답·오류로 결과를 알 수 없으면 null을 반환한다. */
    @Nullable
    ScanReply applyScan(ScanCall call, boolean retryOnce);

    /** API-RNT-37 작업 중 고장 발견 반영을 호출한다. 무응답·오류로 결과를 알 수 없으면 null을 반환한다. */
    @Nullable
    FaultReply reportFault(FaultCall call, boolean retryOnce);

    record ScanCall(
            String bikeNo,
            String scanId,
            String rentalScanType,
            @Nullable String taskId,
            String taskTenantId,
            @Nullable String stationId,
            @Nullable String centerId,
            OffsetDateTime scannedAt) {}

    record ScanReply(
            String result,
            @Nullable String rejectCode,
            boolean isInspection,
            @Nullable Boolean isFirstDock,
            @Nullable String stationStatus) {}

    record FaultCall(
            String bikeNo,
            String scanId,
            @Nullable String taskId,
            String taskTenantId,
            String faultContent,
            OffsetDateTime foundAt) {}

    record FaultReply(String result, @Nullable String rejectCode) {}
}
