package com.moduta.notification.api.me.mapper;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.*;
import com.moduta.notification.application.preference.dto.*;
import org.mapstruct.*;

/** F-NTF-01 알림 수신 설정 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MePreferenceApiMapper {
    @Mapping(target = "action", constant = "SAVE")
    @Mapping(target = "accountId", source = "user.userId")
    @Mapping(target = "expiresAt", source = "user.sessionAbsoluteExpiresAt")
    @Mapping(target = "pushToken", ignore = true)
    AppPreferenceCommand toCommand(CurrentUser user, AppPreferenceRequest.Save request);

    @Mapping(target = "action", constant = "REGISTER")
    @Mapping(target = "accountId", source = "user.userId")
    @Mapping(target = "expiresAt", source = "user.sessionAbsoluteExpiresAt")
    @Mapping(target = "choice", ignore = true)
    AppPreferenceCommand toCommand(CurrentUser user, AppPreferenceRequest.Register request);

    AppPreferenceResponse.Status status(AppPreferenceResult result);

    AppPreferenceResponse.Saved saved(AppPreferenceResult result);

    AppPreferenceResponse.Registration registration(AppPreferenceResult result);
}
