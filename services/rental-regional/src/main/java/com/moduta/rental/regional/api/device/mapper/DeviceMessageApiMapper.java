package com.moduta.rental.regional.api.device.mapper;

import com.moduta.rental.regional.api.device.dto.ReceiveDeviceMessageResponse;
import com.moduta.rental.regional.api.device.dto.ReceiveEventsRequest;
import com.moduta.rental.regional.api.device.dto.ReceiveStatusReportRequest;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageCommand;
import com.moduta.rental.regional.application.device.dto.ReceiveDeviceMessageResult;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-RNT-11·12의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface DeviceMessageApiMapper {

    ReceiveDeviceMessageCommand toCommand(String bikeNo, ReceiveEventsRequest request);

    ReceiveDeviceMessageCommand toCommand(String bikeNo, ReceiveStatusReportRequest request);

    ReceiveDeviceMessageResponse toResponse(ReceiveDeviceMessageResult result);
}
