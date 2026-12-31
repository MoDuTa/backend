package com.moduta.settlement.application.anomaly.mapper;

import com.moduta.settlement.application.anomaly.dto.AnomalyResult;
import com.moduta.settlement.domain.anomaly.SavedAnomaly;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 이상 건을 조회 결과로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AnomalyResultMapper {

    AnomalyResult toResult(SavedAnomaly anomaly);
}
