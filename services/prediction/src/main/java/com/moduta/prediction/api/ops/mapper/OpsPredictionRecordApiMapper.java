package com.moduta.prediction.api.ops.mapper;

import com.moduta.common.core.response.PageResponse;
import com.moduta.prediction.api.ops.dto.GetForecastErrorsResponse;
import com.moduta.prediction.api.ops.dto.ListRefreshRunsResponse;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult;
import com.moduta.prediction.application.query.dto.ListRefreshRunsResult;
import com.moduta.prediction.domain.refresh.RefreshCall;
import com.moduta.prediction.domain.refresh.RefreshRun;
import com.moduta.prediction.infra.KoreanTime;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PRD-05·06의 응답 */
@Mapper(
        uses = KoreanTime.class,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsPredictionRecordApiMapper {

    @Mapping(target = "usageLagged", source = "run.isUsageLagged")
    ListRefreshRunsResponse toResponse(RefreshRun run, List<RefreshCall> calls);

    @Mapping(target = "partial", source = "isPartial")
    @Mapping(target = "stateChanged", source = "isStateChanged")
    ListRefreshRunsResponse.Call toCall(RefreshCall call);

    GetForecastErrorsResponse toResponse(GetForecastErrorsResult result);

    default PageResponse<ListRefreshRunsResponse> toPage(ListRefreshRunsResult result) {
        return PageResponse.of(
                result.runs().stream()
                        .map(row -> toResponse(row.run(), row.calls()))
                        .toList(),
                result.nextCursor(),
                result.size());
    }
}
