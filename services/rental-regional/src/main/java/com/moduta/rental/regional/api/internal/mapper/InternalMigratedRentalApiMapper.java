package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.FindMigrationResultsResponse;
import com.moduta.rental.regional.api.internal.dto.MigratedRentalResponse;
import com.moduta.rental.regional.api.internal.dto.SaveMigratedRentalRequest;
import com.moduta.rental.regional.api.internal.dto.SaveMigratedRentalResponse;
import com.moduta.rental.regional.application.migration.dto.MigrationResult;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalCommand;
import com.moduta.rental.regional.application.migration.dto.SaveMigratedRentalResult;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigrationHeldField;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-44·45의 요청과 응답. 저장한 값이 없으면 빈 값이 아니라 null로 답한다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalMigratedRentalApiMapper {

    SaveMigratedRentalCommand toCommand(SaveMigratedRentalRequest request);

    @Mapping(target = "historyId", source = "result.rental", qualifiedByName = "historyId")
    @Mapping(target = "saved", source = "result.rental")
    SaveMigratedRentalResponse toResponse(SaveMigratedRentalResult result, @Context String tenantId);

    default FindMigrationResultsResponse toResponse(List<MigrationResult> results, @Context String tenantId) {
        return FindMigrationResultsResponse.builder()
                .items(results.stream().map(result -> toItem(result, tenantId)).toList())
                .build();
    }

    @Mapping(target = "historyId", source = "result.rental", qualifiedByName = "historyId")
    @Mapping(target = "saved", source = "result.rental")
    FindMigrationResultsResponse.Item toItem(MigrationResult result, @Context String tenantId);

    @Mapping(target = "tenantId", expression = "java(tenantId)")
    MigratedRentalResponse toSaved(MigratedRental rental, @Context String tenantId);

    @Named("historyId")
    default @Nullable String toHistoryId(@Nullable MigratedRental rental) {
        return rental == null ? null : rental.getHistoryId();
    }

    /** 보류가 아니면 빈 목록이 아니라 null이다. */
    default @Nullable List<String> toHeldFields(@Nullable List<MigrationHeldField> heldFields) {
        return heldFields == null
                ? null
                : heldFields.stream().map(MigrationHeldField::name).toList();
    }

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
