package com.moduta.rental.regional.api.admin.mapper;

import com.moduta.rental.regional.api.admin.dto.GetRentalResponse;
import com.moduta.rental.regional.api.admin.dto.ListRentalsResponse;
import com.moduta.rental.regional.application.rental.dto.GetRentalResult;
import com.moduta.rental.regional.domain.rental.RentalRecord;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-13·14의 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminRentalApiMapper {

    ListRentalsResponse toResponse(RentalRecord rental);

    default GetRentalResponse toResponse(GetRentalResult result) {
        return toResponse(result.rental(), result);
    }

    GetRentalResponse toResponse(RentalRecord rental, GetRentalResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
