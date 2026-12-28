package com.moduta.mileage.api.publicapi.mapper;

import com.moduta.mileage.api.publicapi.dto.StationTargetResponse;
import com.moduta.mileage.application.query.QueryStationTargets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-07 공개 대여소별 마일리지 대상 조회 API 매퍼. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface PublicMileageApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    List<StationTargetResponse> toResponseList(List<QueryStationTargets.StationTargetItem> items);

    StationTargetResponse toResponse(QueryStationTargets.StationTargetItem item);

    default @Nullable OffsetDateTime toKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }
}
