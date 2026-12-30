package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.CountDailyRentalsResponse;
import com.moduta.rental.regional.api.internal.dto.ListDailyRentalsResponse;
import com.moduta.rental.regional.api.internal.dto.ListUnusedFixesResponse;
import com.moduta.rental.regional.application.daily.dto.CountDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListDailyRentalsResult;
import com.moduta.rental.regional.application.daily.dto.ListUnusedFixesResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-40~42의 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalDailyRentalApiMapper {

    CountDailyRentalsResponse toResponse(CountDailyRentalsResult result);

    ListDailyRentalsResponse toResponse(ListDailyRentalsResult result);

    ListUnusedFixesResponse toResponse(ListUnusedFixesResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
