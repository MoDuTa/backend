package com.moduta.rental.central.api.admin.mapper;

import com.moduta.rental.central.api.admin.dto.GetPreservedRentalResponse;
import com.moduta.rental.central.api.admin.dto.ListPreservedRentalsResponse;
import com.moduta.rental.central.application.history.dto.GetPreservedRentalResult;
import com.moduta.rental.central.domain.history.RideFeeRevision;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideReport;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-26·27의 응답. 조회를 전환하는 지자체에는 도난 보류와 요금 미확정 대여가 없다(F-RNT-34). */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface AdminRentalHistoryApiMapper {

    @Mapping(target = "rentalId", source = "rideId")
    @Mapping(target = "status", constant = "ENDED")
    ListPreservedRentalsResponse toResponse(RideHistory ride);

    default GetPreservedRentalResponse toResponse(GetPreservedRentalResult result) {
        return toResponse(result.ride(), result.fees(), result.reports());
    }

    @Mapping(target = "rentalId", source = "ride.rideId")
    @Mapping(target = "status", constant = "ENDED")
    @Mapping(target = "theftHold", constant = "false")
    @Mapping(target = "feePending", constant = "false")
    GetPreservedRentalResponse toResponse(RideHistory ride, List<RideFeeRevision> fees, List<RideReport> reports);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
