package com.moduta.rental.regional.api.internal.mapper;

import com.moduta.rental.regional.api.internal.dto.ResendLostEventRequest;
import com.moduta.rental.regional.api.internal.dto.ResendLostEventResponse;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.rent.dto.ResendLostEventCommand;
import com.moduta.rental.regional.application.rent.dto.ResendStatus;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-46의 요청과 응답 */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface InternalRecoveryApiMapper {

    @Mapping(target = "reason", source = "blockReason")
    ResendLostEventCommand toCommand(ResendLostEventRequest request);

    default ResendLostEventResponse toResponse(ResendStatus status, BlockReason reason) {
        if (status != ResendStatus.RESENT) {
            return new ResendLostEventResponse(status, null);
        }
        return new ResendLostEventResponse(
                status,
                switch (reason) {
                    case SLOT -> "EV-RNT-11";
                    case FEE_PENDING -> "EV-RNT-02";
                });
    }
}
