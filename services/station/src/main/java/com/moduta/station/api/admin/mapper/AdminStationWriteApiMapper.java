package com.moduta.station.api.admin.mapper;

import com.moduta.station.api.admin.dto.ChangeStationRequest;
import com.moduta.station.api.admin.dto.RegisterStationRequest;
import com.moduta.station.api.admin.dto.RegisterStationResponse;
import com.moduta.station.application.station.dto.ChangeStationCommand;
import com.moduta.station.application.station.dto.RegisterStationCommand;
import com.moduta.station.application.station.dto.RegisterStationResult;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminStationWriteApiMapper {
    RegisterStationCommand toCommand(RegisterStationRequest request);

    @Mapping(target = "hoursProvided", expression = "java(request.hasOperatingHoursValue())")
    @Mapping(target = "daysProvided", expression = "java(request.hasClosedDaysValue())")
    ChangeStationCommand toCommand(ChangeStationRequest request);

    RegisterStationResponse toResponse(RegisterStationResult result);
}
