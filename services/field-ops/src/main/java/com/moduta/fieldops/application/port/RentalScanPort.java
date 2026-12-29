package com.moduta.fieldops.application.port;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** F-FOP-07·08·11 지역 rental 현장 작업 반영(API-RNT-34·35·36·37) 포트. */
public interface RentalScanPort {
    /** API-RNT-34 스캔 반영을 호출한다. 무응답·오류로 결과를 알 수 없으면 null을 반환한다. */
    @Nullable
    ScanReply applyScan(ScanCall call, boolean retryOnce);

    /** API-RNT-35 정비센터 입고 반영을 호출한다. 무응답·오류로 결과를 알 수 없으면 null을 반환한다. */
    @Nullable
    IntakeReply applyCenterIntake(IntakeCall call, boolean retryOnce);

    /** API-RNT-36 회수 실패 신고 반영을 호출한다. 무응답·오류로 결과를 알 수 없으면 null을 반환한다. */
    @Nullable
    RecoveryFailureReply reportRecoveryFailure(RecoveryFailureCall call, boolean retryOnce);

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

    record IntakeCall(String bikeNo, String intakeId, String taskTenantId, String centerId, OffsetDateTime intakeAt) {}

    record IntakeReply(String result, @Nullable String rejectCode) {}

    record RecoveryFailureCall(
            String bikeNo, String failureReportId, String taskId, String taskTenantId, OffsetDateTime reportedAt) {}

    record RecoveryFailureReply(String result, @Nullable String rejectCode) {}

    record FaultCall(
            String bikeNo,
            String scanId,
            @Nullable String taskId,
            String taskTenantId,
            String faultContent,
            OffsetDateTime foundAt) {}

    record FaultReply(String result, @Nullable String rejectCode) {}
}
