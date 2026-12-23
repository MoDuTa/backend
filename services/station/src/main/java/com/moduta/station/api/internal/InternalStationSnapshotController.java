package com.moduta.station.api.internal;

import static com.moduta.common.core.service.ServiceModule.FIELD_OPS;
import static com.moduta.common.core.service.ServiceModule.PREDICTION;
import static com.moduta.common.core.service.ServiceModule.RENTAL_REGIONAL;
import static com.moduta.common.core.service.ServiceModule.SIMULATOR;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.station.api.internal.dto.ListStationSnapshotsRequest;
import com.moduta.station.api.internal.dto.StationSnapshotResponse;
import com.moduta.station.api.internal.dto.StationVersionResponse;
import com.moduta.station.api.internal.mapper.InternalStationSnapshotApiMapper;
import com.moduta.station.application.station.FindBeaconStation;
import com.moduta.station.application.station.ListStationSnapshots;
import com.moduta.station.application.station.ListStationVersions;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-STN-11 사본 대조용 조회. */
@RestController
@RequestMapping("/internal/station")
@RequiredArgsConstructor
public class InternalStationSnapshotController {
    private final ListStationVersions versions;
    private final ListStationSnapshots snapshots;
    private final FindBeaconStation findBeaconStation;
    private final InternalStationSnapshotApiMapper mapper;

    /** API-STN-15 대여소 번호와 버전 목록. */
    @AllowedCallers({RENTAL_REGIONAL, FIELD_OPS, PREDICTION, SIMULATOR})
    @GetMapping("/station-versions")
    public PageResponse<StationVersionResponse> versions(@RequestParam(required = false) @Nullable String cursor) {
        var page = versions.execute(cursor);
        return PageResponse.of(mapper.toVersions(page.items()), page.nextKey(), page.size());
    }

    /** API-STN-16 대여소 사본 상세 일괄 조회. */
    @AllowedCallers({RENTAL_REGIONAL, FIELD_OPS, PREDICTION, SIMULATOR})
    @PostMapping("/snapshot-queries")
    public PageResponse<StationSnapshotResponse> snapshots(@RequestBody ListStationSnapshotsRequest request) {
        var rows = snapshots.execute(mapper.toCommand(request));
        return PageResponse.of(mapper.toSnapshots(rows), null, ListStationSnapshots.LIMIT);
    }

    /** API-STN-17 고정 비콘의 현재 설치 지점 조회. */
    @AllowedCallers(RENTAL_REGIONAL)
    @GetMapping("/beacons/stations")
    public PageResponse<StationSnapshotResponse> find(@RequestParam MultiValueMap<String, String> params) {
        var ids = params.get("beaconId");
        if (ids == null || ids.size() != 1) throw new BusinessException(STN_INVALID_INPUT);
        return PageResponse.of(mapper.toSnapshots(findBeaconStation.execute(ids.getFirst())), null, 1);
    }
}
