package com.moduta.prediction.api.internal.mapper;

import com.moduta.prediction.api.internal.dto.GetCenterPlanStateResponse;
import com.moduta.prediction.api.internal.dto.GetCenterPlanStateResponse.PlanStatus;
import com.moduta.prediction.application.query.dto.GetCenterPlanStateResult;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.PlannedStation;
import com.moduta.prediction.domain.relocation.StockStandard;
import com.moduta.prediction.infra.KoreanTime;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PRD-07의 응답 */
@Mapper(
        uses = KoreanTime.class,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalCenterPlanApiMapper {

    /** 유효한 계획이 없으면 센터 번호와 두 상태만 준다. 대여소도 빈 배열이 아니라 null이다. */
    default GetCenterPlanStateResponse toResponse(GetCenterPlanStateResult result) {
        CenterPlan plan = result.plan();
        if (plan != null) {
            return toValid(result, plan);
        }
        return GetCenterPlanStateResponse.builder()
                .centerId(result.centerId())
                .planStatus(PlanStatus.NO_PLAN)
                .refreshStatus(
                        result.refreshStatus() == null
                                ? null
                                : result.refreshStatus().name())
                .build();
    }

    @Mapping(target = "centerId", source = "result.centerId")
    @Mapping(target = "planStatus", constant = "VALID")
    GetCenterPlanStateResponse toValid(GetCenterPlanStateResult result, CenterPlan plan);

    default GetCenterPlanStateResponse.Station toStation(PlannedStation station) {
        return toStation(station, station.standard());
    }

    @Mapping(target = "stationId", source = "standard.stationId")
    GetCenterPlanStateResponse.Station toStation(PlannedStation station, StockStandard standard);
}
