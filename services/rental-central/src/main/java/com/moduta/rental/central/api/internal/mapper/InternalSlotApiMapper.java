package com.moduta.rental.central.api.internal.mapper;

import com.moduta.rental.central.api.internal.dto.AcceptRecoveryRequest;
import com.moduta.rental.central.api.internal.dto.GetSlotResponse;
import com.moduta.rental.central.api.internal.dto.OccupySlotRequest;
import com.moduta.rental.central.api.internal.dto.OccupySlotResponse;
import com.moduta.rental.central.api.internal.dto.PendingFeeResponse;
import com.moduta.rental.central.api.internal.dto.ReoccupySlotRequest;
import com.moduta.rental.central.api.internal.dto.ReoccupySlotResponse;
import com.moduta.rental.central.api.internal.dto.SlotOccupantResponse;
import com.moduta.rental.central.application.slot.dto.OccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotResult;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.slot.SlotAvailability;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-47~50의 요청과 응답. 거절 사유가 없으면 자리를 잡은 것이다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalSlotApiMapper {

    GetSlotResponse toResponse(String userId, SlotAvailability availability);

    OccupySlotCommand toCommand(String userId, OccupySlotRequest request);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"TAKEN\" : \"REJECTED\")")
    OccupySlotResponse toResponse(OccupySlotResult result);

    ReoccupySlotCommand toCommand(String userId, ReoccupySlotRequest request);

    @Mapping(target = "result", expression = "java(result.rejectCode() == null ? \"TAKEN\" : \"REJECTED\")")
    ReoccupySlotResponse toResponse(ReoccupySlotResult result);

    RequestResendCommand toCommand(AcceptRecoveryRequest request);

    SlotOccupantResponse toResponse(SlotOccupant occupant);

    PendingFeeResponse toResponse(PendingFee pendingFee);

    /** DB에서 읽은 시각을 한국 시간대로 적는다(API 명세서 1.2). */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
