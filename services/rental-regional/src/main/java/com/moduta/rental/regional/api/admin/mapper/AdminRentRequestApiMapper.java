package com.moduta.rental.regional.api.admin.mapper;

import com.moduta.rental.regional.api.admin.dto.DecideRentRequestRequest;
import com.moduta.rental.regional.api.admin.dto.DecideRentRequestResponse;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestCommand;
import com.moduta.rental.regional.application.rent.dto.DecideRentRequestResult;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-21의 요청과 응답. 지자체 관리자와 중앙 MASTER의 경로가 함께 쓴다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminRentRequestApiMapper {

    DecideRentRequestCommand toCommand(
            String rentRequestId, String adminId, boolean isCentralMaster, DecideRentRequestRequest request);

    DecideRentRequestResponse toResponse(DecideRentRequestResult result);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
