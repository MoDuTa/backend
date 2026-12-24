package com.moduta.simulator.infra.client.station;

import com.moduta.common.core.http.ModutaHeaders;
import com.moduta.common.core.response.PageResponse;
import com.moduta.simulator.infra.client.station.dto.StationSnapshotClientRequest;
import com.moduta.simulator.infra.client.station.dto.StationSnapshotClientResponse;
import com.moduta.simulator.infra.client.station.dto.StationVersionClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/** 지역 station의 내부 API. */
public interface StationClient {

    /** API-STN-15 */
    @GetExchange("/internal/station/station-versions")
    PageResponse<StationVersionClientResponse> listVersions(
            @RequestHeader(ModutaHeaders.TENANT_ID) String tenantId,
            @RequestParam(required = false) @Nullable String cursor);

    /** API-STN-16 */
    @PostExchange("/internal/station/snapshot-queries")
    PageResponse<StationSnapshotClientResponse> getSnapshots(
            @RequestHeader(ModutaHeaders.TENANT_ID) String tenantId, @RequestBody StationSnapshotClientRequest request);
}
