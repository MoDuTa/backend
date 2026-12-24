package com.moduta.report.infra.client.rental;

import com.moduta.common.core.http.ModutaHeaders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/** F-RPT-01·03 지역 rental 내부 API 클라이언트(API-RNT-28·29·30·31·32·33). */
public interface RentalClient {

    @PostExchange("/internal/rental/user-reports/unlock-failures")
    JsonNode reportUnlockFailure(
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey, @RequestBody JsonNode request);

    @PostExchange("/internal/rental/user-reports/return-failures")
    JsonNode reportReturnFailure(
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey, @RequestBody JsonNode request);

    @PostExchange("/internal/rental/user-reports/{reportId}/resolutions")
    JsonNode resolveUserReport(
            @PathVariable("reportId") String reportId,
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @RequestBody JsonNode request);

    @PostExchange("/internal/rental/theft-reports")
    JsonNode reportTheft(
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey, @RequestBody JsonNode request);

    @PostExchange("/internal/rental/bikes/{bikeNo}/breakdown-reports")
    JsonNode reportBreakdown(
            @PathVariable("bikeNo") String bikeNo,
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @RequestBody JsonNode request);

    @PostExchange("/internal/rental/bikes/{bikeNo}/site-checks")
    JsonNode submitSiteCheck(
            @PathVariable("bikeNo") String bikeNo,
            @RequestHeader(ModutaHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @RequestBody JsonNode request);
}
