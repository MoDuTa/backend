package com.moduta.rental.regional.infra.client.bike;

import com.moduta.common.core.response.PageResponse;
import com.moduta.rental.regional.infra.client.bike.dto.BikeSnapshotClientResponse;
import com.moduta.rental.regional.infra.client.bike.dto.BikeVersionClientResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/** 같은 지역 bike의 내부 API. */
public interface BikeClient {

    /** API-BIK-16 */
    @GetExchange("/internal/bike/bikes/versions")
    PageResponse<BikeVersionClientResponse> listVersions(@RequestParam(required = false) @Nullable String cursor);

    /**
     * API-BIK-17
     *
     * @param bikeNos 쉼표로 이은 자전거 식별번호
     */
    @GetExchange("/internal/bike/bikes/snapshots")
    PageResponse<BikeSnapshotClientResponse> getSnapshots(@RequestParam String bikeNos);
}
