package com.moduta.prediction.api.central;

import com.moduta.prediction.api.admin.dto.ListStationPredictionsResponse;
import com.moduta.prediction.api.admin.mapper.AdminStationPredictionApiMapper;
import com.moduta.prediction.api.dto.IdFormats;
import com.moduta.prediction.api.dto.PagedDataResponse;
import com.moduta.prediction.application.query.ListStationPredictions;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-PRD-01 예측 현황 조회. 중앙 관리자가 고른 지자체 하나를 본다(R-PRD-04). */
@RestController
@RequestMapping("/central/prediction/stations")
@RequiredArgsConstructor
public class CentralStationPredictionController {

    private final ListStationPredictions listStationPredictions;
    private final AdminStationPredictionApiMapper mapper;

    /** API-PRD-03 관리자 재고·예측 현황 조회(중앙 관리자) */
    @GetMapping
    public PagedDataResponse<ListStationPredictionsResponse> listStationPredictions(
            @RequestParam(defaultValue = "") @Size(max = 50)
                    List<@NotNull @Pattern(regexp = IdFormats.ID) String> stationIds,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int size) {
        return mapper.toPage(listStationPredictions.execute(stationIds, cursor, size));
    }
}
