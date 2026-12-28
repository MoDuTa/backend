package com.moduta.mileage.api.publicapi;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.mileage.api.publicapi.dto.StationTargetQueryRequest;
import com.moduta.mileage.api.publicapi.dto.StationTargetResponse;
import com.moduta.mileage.api.publicapi.mapper.PublicMileageApiMapper;
import com.moduta.mileage.application.query.QueryStationTargets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API-MIL-07 비로그인 공개 대여소별 마일리지 대상 조회 컨트롤러. */
@RestController
@RequestMapping("/mileage")
@RequiredArgsConstructor
public class PublicMileageController {

    private final QueryStationTargets queryStationTargets;
    private final PublicMileageApiMapper mapper;

    /** API-MIL-07 대여소별 마일리지 대상 조회. */
    @PostMapping("/station-target-queries")
    public ApiResponse<List<StationTargetResponse>> queryStationTargets(
            @RequestBody StationTargetQueryRequest request) {
        List<QueryStationTargets.StationTargetItem> items =
                queryStationTargets.execute(request.tenantId(), request.stationIds());
        return ApiResponse.of(mapper.toResponseList(items));
    }
}
