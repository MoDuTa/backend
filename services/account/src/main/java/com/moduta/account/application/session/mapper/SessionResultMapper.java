package com.moduta.account.application.session.mapper;

import com.moduta.account.application.session.SigningKeys;
import com.moduta.account.application.session.dto.*;
import com.moduta.account.domain.SessionState;
import org.mapstruct.Mapper;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface SessionResultMapper {
    CheckSessionResult toResult(SessionState.Snapshot snapshot);

    SigningKeyResult toResult(SigningKeys.Key key);
}
