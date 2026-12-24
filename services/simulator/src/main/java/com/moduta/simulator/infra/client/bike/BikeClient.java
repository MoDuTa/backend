package com.moduta.simulator.infra.client.bike;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.PageResponse;
import com.moduta.simulator.infra.client.bike.dto.BikeSnapshotClientResponse;
import com.moduta.simulator.infra.client.bike.dto.BikeVersionClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** 지역 bike의 내부 API. */
public interface BikeClient {

    /** API-BIK-16 */
    @GetExchange("/internal/bike/bikes/versions")
    PageResponse<BikeVersionClientResponse> listVersions(
            @RequestHeader(ModutaHeaders.TENANT_ID) String tenantId,
            @RequestParam(required = false) @Nullable String cursor);

    /**
     * API-BIK-17
     *
     * @param bikeNos 쉼표로 이은 자전거 식별번호
     */
    @GetExchange("/internal/bike/bikes/snapshots")
    PageResponse<BikeSnapshotClientResponse> getSnapshots(
            @RequestHeader(ModutaHeaders.TENANT_ID) String tenantId, @RequestParam String bikeNos);
}
