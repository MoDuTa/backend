package com.moduta.station.api.open;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.station.api.open.dto.GetPublicStationResponse;
import com.moduta.station.api.open.dto.PublicStationListResponse;
import com.moduta.station.api.open.mapper.OpenStationApiMapper;
import com.moduta.station.application.map.GetPublicStation;
import com.moduta.station.application.map.GetStationMap;
import com.moduta.station.application.map.SearchStations;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-STN-01 시민 지도에서 대여소 찾기. 선택 지역은 공통 필터가 확인하고 공개 조회에는 로그인이 필요 없다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/station")
public class OpenStationController {
    private final OpenStationApiMapper mapper;
    private final GetStationMap map;
    private final SearchStations search;
    private final GetPublicStation detail;

    @GetMapping("/maps")
    public PublicStationListResponse getMap(
            @RequestParam(required = false) @Nullable String south,
            @RequestParam(required = false) @Nullable String west,
            @RequestParam(required = false) @Nullable String north,
            @RequestParam(required = false) @Nullable String east) {
        return mapper.toMapResponse(map.execute(mapper.toCommand(south, west, north, east)));
    }

    @GetMapping("/searches")
    public PublicStationListResponse searchStations(@RequestParam(required = false) @Nullable String q) {
        return mapper.toSearchResponse(search.execute(q));
    }

    @GetMapping("/stations/{stationId}")
    public ApiResponse<GetPublicStationResponse> getStation(@PathVariable String stationId) {
        return ApiResponse.of(mapper.toResponse(detail.execute(stationId)));
    }
}
