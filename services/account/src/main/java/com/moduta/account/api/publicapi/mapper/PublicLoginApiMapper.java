package com.moduta.account.api.publicapi.mapper;

import com.moduta.account.api.publicapi.dto.*;
import com.moduta.account.application.session.dto.*;
import org.mapstruct.Mapper;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface PublicLoginApiMapper {
    LoginAdminCommand toCommand(LoginAdminRequest request);

    LoginAdminResponse toResponse(LoginAdminResult result);
}
