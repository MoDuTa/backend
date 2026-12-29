package com.moduta.fieldops.infra.client;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.infra.client.RentalHttpClient.CenterIntakeBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.FaultBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.RecoveryFailureBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.ScanBody;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-07·08·11 지역 rental 현장 작업 반영(API-RNT-34·35·36·37) 구현. */
@Component
@RequiredArgsConstructor
@Slf4j
class HttpRentalScanPort implements RentalScanPort {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final RentalHttpClient client;

    @Override
    public @Nullable ScanReply applyScan(ScanCall call, boolean retryOnce) {
        var body = new ScanBody(
                call.scanId(),
                call.rentalScanType(),
                call.taskId(),
                call.taskTenantId(),
                call.stationId(),
                call.centerId(),
                call.scannedAt().withOffsetSameInstant(KST).toString());
        JsonNode data = invoke(
                "API-RNT-34", call.scanId(), () -> client.applyScan(call.bikeNo(), call.scanId(), body), retryOnce);
        if (data == null) {
            return null;
        }
        ValidatedOutcome outcome = validateOutcome("API-RNT-34", "scanId", call.scanId(), "APPLIED", data);
        if (outcome == null) {
            return null;
        }
        return new ScanReply(
                outcome.result(),
                outcome.rejectCode(),
                data.path("isInspection").asBoolean(false),
                data.path("isFirstDock").isBoolean() ? data.path("isFirstDock").asBoolean() : null,
                text(data, "stationStatus"));
    }

    @Override
    public @Nullable IntakeReply applyCenterIntake(IntakeCall call, boolean retryOnce) {
        var body = new CenterIntakeBody(
                call.intakeId(),
                call.taskTenantId(),
                call.centerId(),
                call.intakeAt().withOffsetSameInstant(KST).toString());
        JsonNode data = invoke(
                "API-RNT-35",
                call.intakeId(),
                () -> client.applyCenterIntake(call.bikeNo(), call.intakeId(), body),
                retryOnce);
        ValidatedOutcome outcome = validateOutcome("API-RNT-35", "intakeId", call.intakeId(), "APPLIED", data);
        if (outcome == null) {
            return null;
        }
        return new IntakeReply(outcome.result(), outcome.rejectCode());
    }

    @Override
    public @Nullable RecoveryFailureReply reportRecoveryFailure(RecoveryFailureCall call, boolean retryOnce) {
        var body = new RecoveryFailureBody(
                call.failureReportId(),
                call.taskId(),
                call.taskTenantId(),
                call.reportedAt().withOffsetSameInstant(KST).toString());
        JsonNode data = invoke(
                "API-RNT-36",
                call.failureReportId(),
                () -> client.reportRecoveryFailure(call.bikeNo(), call.failureReportId(), body),
                retryOnce);
        ValidatedOutcome outcome =
                validateOutcome("API-RNT-36", "failureReportId", call.failureReportId(), "APPLIED", data);
        if (outcome == null) {
            return null;
        }
        return new RecoveryFailureReply(outcome.result(), outcome.rejectCode());
    }

    @Override
    public @Nullable FaultReply reportFault(FaultCall call, boolean retryOnce) {
        var body = new FaultBody(
                call.scanId(),
                call.taskId(),
                call.taskTenantId(),
                call.faultContent(),
                call.foundAt().withOffsetSameInstant(KST).toString());
        JsonNode data = invoke(
                "API-RNT-37", call.scanId(), () -> client.reportFault(call.bikeNo(), call.scanId(), body), retryOnce);
        ValidatedOutcome outcome = validateOutcome("API-RNT-37", "scanId", call.scanId(), "INSPECTION_REQUESTED", data);
        if (outcome == null) {
            return null;
        }
        return new FaultReply(outcome.result(), outcome.rejectCode());
    }

    private record ValidatedOutcome(String result, @Nullable String rejectCode) {}

    private @Nullable ValidatedOutcome validateOutcome(
            String apiName, String idField, String expectedId, String appliedResult, @Nullable JsonNode data) {
        if (data == null) {
            return null;
        }
        String responseId = text(data, idField);
        if (!expectedId.equals(responseId)) {
            log.error("rental {} 응답 {} 불일치 expected={} actual={}", apiName, idField, expectedId, responseId);
            return null;
        }
        String result = text(data, "result");
        if (appliedResult.equals(result)) {
            if (!isNullOrMissing(data, "rejectCode")) {
                log.error("rental {} {} 응답에 rejectCode가 포함됨 {}={}", apiName, result, idField, expectedId);
                return null;
            }
            return new ValidatedOutcome(appliedResult, null);
        }
        if ("REJECTED".equals(result)) {
            String rejectCode = text(data, "rejectCode");
            if (rejectCode == null || rejectCode.isBlank()) {
                log.error("rental {} REJECTED 응답에 rejectCode가 없습니다 {}={}", apiName, idField, expectedId);
                return null;
            }
            return new ValidatedOutcome("REJECTED", rejectCode);
        }
        log.error("rental {} 응답 result가 올바르지 않습니다 {}={} result={}", apiName, idField, expectedId, result);
        return null;
    }

    private static boolean isNullOrMissing(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull();
    }

    private @Nullable JsonNode invoke(
            String apiName, String requestKey, Supplier<@Nullable JsonNode> call, boolean retryOnce) {
        int maxAttempts = retryOnce ? 2 : 1;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode response = call.get();
                if (response == null || !response.path("data").isObject()) {
                    log.warn("rental {} 응답 형식 오류 key={} attempt={}", apiName, requestKey, attempt);
                    if (attempt >= maxAttempts) {
                        return null;
                    }
                    continue;
                }
                return response.path("data");
            } catch (RemoteCallException ex) {
                Integer status = ex.getStatus();
                if (status != null && status >= 400 && status < 500) {
                    // API 명세서 3.4: 400 RNT_INVALID_REQUEST, 409 RNT_REQUEST_CONFLICT는 처리 중 유지 후 오류 기록
                    log.error(
                            "rental {} 4xx 응답으로 처리 중 유지 key={} status={} code={}",
                            apiName,
                            requestKey,
                            status,
                            ex.getCode());
                    return null;
                }
                log.warn("rental {} 무응답·일시 오류 key={} attempt={} status={}", apiName, requestKey, attempt, status);
                if (attempt >= maxAttempts) {
                    return null;
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "rental {} 호출 예외 key={} attempt={} type={}",
                        apiName,
                        requestKey,
                        attempt,
                        ex.getClass().getSimpleName());
                if (attempt >= maxAttempts) {
                    return null;
                }
            }
        }
        return null;
    }

    private static @Nullable String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}
