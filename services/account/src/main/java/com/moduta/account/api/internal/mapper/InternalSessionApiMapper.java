package com.moduta.account.api.internal.mapper;

import com.moduta.account.api.internal.dto.*;
import com.moduta.account.application.session.dto.*;
import org.mapstruct.Mapper;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalSessionApiMapper {
    CheckSessionCommand toCommand(CheckSessionRequest request);

    CheckSessionResponse toResponse(CheckSessionResult result);

    SigningKeysResponse toResponse(SigningKeysResult result);

    SigningKeyResponse toResponse(SigningKeyResult result);
}
