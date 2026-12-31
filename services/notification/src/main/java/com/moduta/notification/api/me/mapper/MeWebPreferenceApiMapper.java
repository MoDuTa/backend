package com.moduta.notification.api.me.mapper;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.*;
import com.moduta.notification.application.preference.dto.*;
import org.mapstruct.*;

/** F-NTF-01 알림 수신 설정 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MeWebPreferenceApiMapper {
    @Mapping(target = "accountId", source = "userId")
    @Mapping(target = "popupEnabled", ignore = true)
    WebPreferenceCommand toCommand(CurrentUser user);

    @Mapping(target = "accountId", source = "user.userId")
    WebPreferenceCommand toCommand(CurrentUser user, WebPreferenceRequest request);

    WebPreferenceResponse toResponse(WebPreferenceResult result);
}
