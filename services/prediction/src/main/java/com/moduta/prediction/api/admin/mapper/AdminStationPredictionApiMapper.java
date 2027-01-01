package com.moduta.prediction.api.admin.mapper;

import com.moduta.prediction.api.admin.dto.ListStationPredictionsResponse;
import com.moduta.prediction.api.dto.PagedDataResponse;
import com.moduta.prediction.application.query.dto.ListStationPredictionsResult;
import com.moduta.prediction.domain.forecast.Forecast;
import com.moduta.prediction.infra.KoreanTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PRD-02~04의 응답 */
@Mapper(
        uses = KoreanTime.class,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminStationPredictionApiMapper {

    ListStationPredictionsResponse toResponse(ListStationPredictionsResult result);

    /** 예측 대상이 아닌 대여소의 예측값은 빈 배열이 아니라 null이다. */
    default @Nullable List<ListStationPredictionsResponse.Forecast> toForecasts(@Nullable List<Forecast> forecasts) {
        return forecasts == null
                ? null
                : forecasts.stream().map(this::toForecast).toList();
    }

    ListStationPredictionsResponse.Forecast toForecast(Forecast forecast);

    default PagedDataResponse<ListStationPredictionsResponse> toPage(ListStationPredictionsResult result) {
        return PagedDataResponse.of(toResponse(result), result.nextCursor(), result.size());
    }
}
