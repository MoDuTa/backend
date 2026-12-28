package com.moduta.fieldops.api.driver.mapper;

import com.moduta.fieldops.api.driver.dto.DriverResponse;
import com.moduta.fieldops.application.session.dto.SessionResult;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.NullValueMappingStrategy;

/** F-FOP-05 배송기사 API와 업무 결과 변환. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface DriverApiMapper {
    @Named("nullableSession")
    default DriverResponse.@Nullable Session toNullableSession(SessionResult.@Nullable ActiveSession value) {
        return value == null ? null : toSession(value);
    }

    DriverResponse.Session toSession(SessionResult.ActiveSession value);

    @Named("nullableCenter")
    default DriverResponse.@Nullable Center toNullableCenter(SessionResult.@Nullable Center value) {
        return value == null ? null : toCenter(value);
    }

    DriverResponse.Center toCenter(SessionResult.Center value);

    DriverResponse.Today toResponse(SessionResult.Today value);

    @Named("nullableNextVisit")
    default DriverResponse.@Nullable NextVisit toNullableNextVisit(SessionResult.@Nullable NextVisit value) {
        return value == null ? null : toNextVisit(value);
    }

    DriverResponse.NextVisit toNextVisit(SessionResult.NextVisit value);

    @Mapping(target = "session", qualifiedByName = "nullableSession")
    @Mapping(target = "center", qualifiedByName = "nullableCenter")
    @Mapping(target = "nextVisit", qualifiedByName = "nullableNextVisit")
    DriverResponse.Home toResponse(SessionResult.Home value);

    DriverResponse.Started toResponse(SessionResult.Started value);

    DriverResponse.Ended toResponse(SessionResult.Ended value);
}
