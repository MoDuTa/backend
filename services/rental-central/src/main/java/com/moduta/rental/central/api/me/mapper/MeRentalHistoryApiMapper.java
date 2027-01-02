package com.moduta.rental.central.api.me.mapper;

import com.moduta.rental.central.api.me.dto.GetCurrentSlotResponse;
import com.moduta.rental.central.api.me.dto.GetRideResponse;
import com.moduta.rental.central.api.me.dto.ListRidesResponse;
import com.moduta.rental.central.application.history.dto.GetMyRideResult;
import com.moduta.rental.central.application.history.dto.MyRideResult;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideReport;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-23~25의 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MeRentalHistoryApiMapper {

    GetCurrentSlotResponse toResponse(SlotOccupant occupant);

    ListRidesResponse toResponse(MyRideResult result);

    default GetRideResponse toResponse(GetMyRideResult result) {
        return toResponse(result.ride(), result.reports());
    }

    GetRideResponse toResponse(RideHistory ride, List<RideReport> reports);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
