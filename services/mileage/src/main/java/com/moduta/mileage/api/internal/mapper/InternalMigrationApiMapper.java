package com.moduta.mileage.api.internal.mapper;

import com.moduta.mileage.api.internal.dto.AdjustMigrationResponse;
import com.moduta.mileage.api.internal.dto.QueryMigrationResultsResponse;
import com.moduta.mileage.api.internal.dto.StoreMigrationResponse;
import com.moduta.mileage.application.migration.AdjustMigratedMileage;
import com.moduta.mileage.application.migration.QueryMigrationResults;
import com.moduta.mileage.application.migration.StoreMigratedMileage;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** API-MIL-12·13·14 이관 저장·정정·결과 조회 API 매퍼. */
@Mapper(componentModel = "spring", nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalMigrationApiMapper {

    ZoneOffset KST = ZoneOffset.ofHours(9);

    StoreMigrationResponse toStoreResponse(StoreMigratedMileage.Result result);

    AdjustMigrationResponse toAdjustResponse(AdjustMigratedMileage.Result result);

    QueryMigrationResultsResponse toQueryResponse(QueryMigrationResults.Result result);

    default QueryMigrationResultsResponse.ResultItem toQueryItem(QueryMigrationResults.Item item) {
        return QueryMigrationResultsResponse.ResultItem.builder()
                .requestId(item.requestId())
                .result(item.result())
                .rejectReason(item.rejectReason())
                .linkedRequestId(item.linkedRequestId())
                .migrationId(item.migrationId())
                .adjustmentId(item.adjustmentId())
                .decidedAt(toKst(item.decidedAt()))
                .stored(item.stored() == null ? null : toStoreResponse(item.stored()))
                .adjustment(item.adjustment() == null ? null : toAdjustResponse(item.adjustment()))
                .build();
    }

    default @Nullable OffsetDateTime toKst(@Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(KST);
    }
}
