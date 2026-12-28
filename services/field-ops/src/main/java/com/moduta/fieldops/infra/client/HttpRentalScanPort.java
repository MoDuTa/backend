package com.moduta.fieldops.infra.client;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.fieldops.application.port.RentalScanPort;
import com.moduta.fieldops.infra.client.RentalHttpClient.FaultBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.ScanBody;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-07·11 지역 rental 현장 작업 반영(API-RNT-34·37) 구현. */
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
        String result = text(data, "result");
        if (result == null) {
            log.error("rental API-RNT-34 응답에 result가 없습니다 scanId={}", call.scanId());
            return null;
        }
        return new ScanReply(
                result,
                text(data, "rejectCode"),
                data.path("isInspection").asBoolean(false),
                data.path("isFirstDock").isBoolean() ? data.path("isFirstDock").asBoolean() : null,
                text(data, "stationStatus"));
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
        if (data == null) {
            return null;
        }
        String result = text(data, "result");
        if (result == null) {
            log.error("rental API-RNT-37 응답에 result가 없습니다 scanId={}", call.scanId());
            return null;
        }
        return new FaultReply(result, text(data, "rejectCode"));
    }

    private @Nullable JsonNode invoke(
            String apiName, String scanId, Supplier<@Nullable JsonNode> call, boolean retryOnce) {
        int maxAttempts = retryOnce ? 2 : 1;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode response = call.get();
                if (response == null || !response.path("data").isObject()) {
                    log.warn("rental {} 응답 형식 오류 scanId={} attempt={}", apiName, scanId, attempt);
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
                            "rental {} 4xx 응답으로 스캔 처리 중 유지 scanId={} status={} code={}",
                            apiName,
                            scanId,
                            status,
                            ex.getCode());
                    return null;
                }
                log.warn("rental {} 무응답·일시 오류 scanId={} attempt={} status={}", apiName, scanId, attempt, status);
                if (attempt >= maxAttempts) {
                    return null;
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "rental {} 호출 예외 scanId={} attempt={} type={}",
                        apiName,
                        scanId,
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
