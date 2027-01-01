package com.moduta.prediction.api.ops;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.prediction.api.dto.IdFormats;
import com.moduta.prediction.api.ops.dto.GetForecastErrorsResponse;
import com.moduta.prediction.api.ops.dto.ListRefreshRunsResponse;
import com.moduta.prediction.api.ops.mapper.OpsPredictionRecordApiMapper;
import com.moduta.prediction.application.query.GetForecastErrors;
import com.moduta.prediction.application.query.ListRefreshRuns;
import com.moduta.prediction.domain.QueryPeriod;
import com.moduta.prediction.domain.forecast.ForecastFilter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-PRD-02 갱신 기록·예측 오차 조회. ROOT가 고른 지자체 하나를 본다(R-PRD-04). */
@RestController
@RequestMapping("/ops/prediction")
@RequiredArgsConstructor
public class OpsPredictionRecordController {

    private final ListRefreshRuns listRefreshRuns;
    private final GetForecastErrors getForecastErrors;
    private final OpsPredictionRecordApiMapper mapper;

    /** API-PRD-05 갱신 기록 목록 조회. 기본 크기는 하루 치다. */
    @GetMapping("/refresh-runs")
    public PageResponse<ListRefreshRunsResponse> listRefreshRuns(
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) @Pattern(regexp = IdFormats.VERSION) @Nullable String bundleVersion,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "144") @Min(1) @Max(500) int size) {
        return mapper.toPage(listRefreshRuns.execute(new QueryPeriod(from, to), bundleVersion, cursor, size));
    }

    /** API-PRD-06 예측 오차 집계 조회 */
    @GetMapping("/forecast-errors")
    public ApiResponse<GetForecastErrorsResponse> getForecastErrors(
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) @Pattern(regexp = IdFormats.VERSION) @Nullable String forecastModelVersion,
            @RequestParam(required = false) @Pattern(regexp = IdFormats.ID) @Nullable String stationId,
            @RequestParam(defaultValue = "false") boolean excludeIntervened) {
        ForecastFilter filter = new ForecastFilter(new QueryPeriod(from, to), forecastModelVersion, stationId);
        return ApiResponse.of(mapper.toResponse(getForecastErrors.execute(filter, excludeIntervened)));
    }
}
