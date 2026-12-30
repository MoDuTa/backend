package com.moduta.fieldops.infra.client;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-FOP-07·08·09·11 지역 rental 현장 작업 반영(API-RNT-34·35·36·37)과 현장 현황 조회(API-RNT-39) HTTP 클라이언트. */
public interface RentalHttpClient {
    @GetExchange("/internal/rental/field-status")
    JsonNode fieldStatus();

    @PostExchange("/internal/rental/bikes/{bikeNo}/scans")
    JsonNode applyScan(
            @PathVariable String bikeNo,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ScanBody body);

    @PostExchange("/internal/rental/bikes/{bikeNo}/center-intakes")
    JsonNode applyCenterIntake(
            @PathVariable String bikeNo,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody CenterIntakeBody body);

    @PostExchange("/internal/rental/bikes/{bikeNo}/recovery-failures")
    JsonNode reportRecoveryFailure(
            @PathVariable String bikeNo,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody RecoveryFailureBody body);

    @PostExchange("/internal/rental/bikes/{bikeNo}/field-faults")
    JsonNode reportFault(
            @PathVariable String bikeNo,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody FaultBody body);

    record ScanBody(
            String scanId,
            String scanType,
            @Nullable String taskId,
            String taskTenantId,
            @Nullable String stationId,
            @Nullable String centerId,
            String scannedAt) {}

    record CenterIntakeBody(String intakeId, String taskTenantId, String centerId, String intakeAt) {}

    record RecoveryFailureBody(String failureReportId, String taskId, String taskTenantId, String reportedAt) {}

    record FaultBody(
            String scanId, @Nullable String taskId, String taskTenantId, String faultContent, String foundAt) {}
}
