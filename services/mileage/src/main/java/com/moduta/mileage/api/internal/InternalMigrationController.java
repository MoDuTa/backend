package com.moduta.mileage.api.internal;

import static com.moduta.common.core.service.ServiceModule.INTEGRATION;
import static com.moduta.common.core.service.ServiceModule.TENANT;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.mileage.api.internal.dto.AdjustMigrationRequest;
import com.moduta.mileage.api.internal.dto.AdjustMigrationResponse;
import com.moduta.mileage.api.internal.dto.QueryMigrationResultsRequest;
import com.moduta.mileage.api.internal.dto.QueryMigrationResultsResponse;
import com.moduta.mileage.api.internal.dto.StoreMigrationRequest;
import com.moduta.mileage.api.internal.dto.StoreMigrationResponse;
import com.moduta.mileage.api.internal.mapper.InternalMigrationApiMapper;
import com.moduta.mileage.application.migration.AdjustMigratedMileage;
import com.moduta.mileage.application.migration.QueryMigrationResults;
import com.moduta.mileage.application.migration.StoreMigratedMileage;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-12·13·14 내부 기존 서비스 마일리지 이관 저장·정정·저장 결과 조회 컨트롤러. */
@RestController
@RequestMapping("/internal/mileage")
@RequiredArgsConstructor
public class InternalMigrationController {

    private final StoreMigratedMileage storeMigratedMileage;
    private final AdjustMigratedMileage adjustMigratedMileage;
    private final QueryMigrationResults queryMigrationResults;
    private final InternalMigrationApiMapper mapper;

    /** API-MIL-12 기존 서비스 마일리지 이관 저장(호출자: integration). */
    @AllowedCallers(INTEGRATION)
    @PostMapping("/migrations")
    public ApiResponse<StoreMigrationResponse> store(
            @RequestHeader(value = ModutaHeaders.TENANT_ID, required = false) @Nullable String tenantId,
            @RequestHeader(value = ModutaHeaders.IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
            @RequestBody StoreMigrationRequest req) {
        StoreMigratedMileage.Result result = storeMigratedMileage.execute(
                tenantId,
                idempotencyKey,
                new StoreMigratedMileage.Command(
                        req.requestId(),
                        req.tenantId(),
                        req.legacyOrgId(),
                        req.sourceSystemId(),
                        req.closureRef(),
                        req.closureConfirmedAt() == null
                                ? null
                                : req.closureConfirmedAt().toInstant(),
                        req.sourceVersion(),
                        req.versionNo(),
                        req.migrationRef(),
                        req.userId(),
                        req.accountRequestId(),
                        req.sourceRecordId(),
                        req.walletId(),
                        req.walletSeq(),
                        req.walletUnit(),
                        req.sourceAmount(),
                        req.originalExpiry()));
        return ApiResponse.of(mapper.toStoreResponse(result));
    }

    /** API-MIL-13 이관 금액 정정(호출자: integration). */
    @AllowedCallers(INTEGRATION)
    @PostMapping("/migrations/{migrationId}/adjustments")
    public ApiResponse<AdjustMigrationResponse> adjust(
            @RequestHeader(value = ModutaHeaders.TENANT_ID, required = false) @Nullable String tenantId,
            @RequestHeader(value = ModutaHeaders.IDEMPOTENCY_KEY, required = false) @Nullable String idempotencyKey,
            @PathVariable String migrationId,
            @RequestBody AdjustMigrationRequest req) {
        AdjustMigratedMileage.Result result = adjustMigratedMileage.execute(
                tenantId,
                idempotencyKey,
                migrationId,
                new AdjustMigratedMileage.Command(
                        req.requestId(),
                        req.tenantId(),
                        req.legacyOrgId(),
                        req.userId(),
                        req.versionNo(),
                        req.sourceVersion(),
                        req.finalAmount(),
                        req.walletUnit(),
                        req.reason()));
        return ApiResponse.of(mapper.toAdjustResponse(result));
    }

    /** API-MIL-14 이관 저장 결과 조회(호출자: integration, tenant). */
    @AllowedCallers({INTEGRATION, TENANT})
    @PostMapping("/migration-result-queries")
    public ApiResponse<QueryMigrationResultsResponse> queryResults(
            @RequestHeader(value = ModutaHeaders.TENANT_ID, required = false) @Nullable String tenantId,
            @RequestBody QueryMigrationResultsRequest req) {
        QueryMigrationResults.Result result = queryMigrationResults.execute(
                tenantId, new QueryMigrationResults.Command(req.tenantId(), req.requestType(), req.requestIds()));
        return ApiResponse.of(mapper.toQueryResponse(result));
    }
}
