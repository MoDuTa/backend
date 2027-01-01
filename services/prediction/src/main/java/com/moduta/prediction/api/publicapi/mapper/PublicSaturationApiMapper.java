package com.moduta.prediction.api.publicapi.mapper;

import com.moduta.prediction.api.publicapi.dto.GetSaturationLevelsResponse;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult;
import com.moduta.prediction.infra.KoreanTime;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-PRD-01의 응답 */
@Mapper(
        uses = KoreanTime.class,
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface PublicSaturationApiMapper {

    GetSaturationLevelsResponse toResponse(GetSaturationLevelsResult result);
}
