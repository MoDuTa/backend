package com.moduta.rental.regional.api.admin.mapper;

import com.moduta.rental.regional.api.admin.dto.ListBikesResponse;
import com.moduta.rental.regional.api.admin.dto.ListUnrecoveredBikesResponse;
import com.moduta.rental.regional.api.admin.dto.ListUsageHistoriesResponse;
import com.moduta.rental.regional.api.admin.dto.RestoreFoundBikeRequest;
import com.moduta.rental.regional.api.admin.dto.RestoreFoundBikeResponse;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeResult;
import com.moduta.rental.regional.domain.bike.BikeRecord;
import com.moduta.rental.regional.domain.bike.UnrecoveredBike;
import com.moduta.rental.regional.domain.bike.UsageHistory;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-15~17의 응답과 API-RNT-22의 요청·응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminBikeApiMapper {

    ListBikesResponse toResponse(BikeRecord bike);

    ListUsageHistoriesResponse toResponse(UsageHistory history);

    ListUnrecoveredBikesResponse toResponse(UnrecoveredBike bike);

    RestoreFoundBikeCommand toCommand(String bikeNo, String adminId, RestoreFoundBikeRequest request);

    @Mapping(target = "longUnrecovered", source = "isLongUnrecovered")
    RestoreFoundBikeResponse toResponse(RestoreFoundBikeResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
