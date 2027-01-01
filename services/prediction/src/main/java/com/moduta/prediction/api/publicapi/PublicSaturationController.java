package com.moduta.prediction.api.publicapi;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.prediction.api.publicapi.dto.GetSaturationLevelsRequest;
import com.moduta.prediction.api.publicapi.dto.GetSaturationLevelsResponse;
import com.moduta.prediction.api.publicapi.mapper.PublicSaturationApiMapper;
import com.moduta.prediction.application.query.GetSaturationLevels;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F-PRD-01 예측 현황 조회(시민 지도). 로그인 없이 쓴다. */
@RestController
@RequestMapping("/prediction")
@RequiredArgsConstructor
public class PublicSaturationController {

    private final GetSaturationLevels getSaturationLevels;
    private final PublicSaturationApiMapper mapper;

    /** API-PRD-01 지도용 포화도 조회. 번호가 길어 POST로 받지만 값을 바꾸지 않는다 */
    @PostMapping("/saturation-queries")
    public ApiResponse<GetSaturationLevelsResponse> getSaturationLevels(
            @Valid @RequestBody GetSaturationLevelsRequest request) {
        return ApiResponse.of(mapper.toResponse(getSaturationLevels.execute(request.getStationIds())));
    }
}
