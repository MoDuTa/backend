package com.moduta.notification.api.me.mapper;

import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.WebConnectionResponse;
import com.moduta.notification.application.popup.dto.*;
import org.jspecify.annotations.Nullable;
import org.mapstruct.*;

/** F-NTF-03 알림 저장 및 전송 */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface MeWebConnectionApiMapper {
    default WebConnectionCommand toCommand(CurrentUser user, @Nullable String connectionId) {
        var tenant = user.tenantId();
        return WebConnectionCommand.builder()
                .connectionId(connectionId)
                .accountId(user.userId())
                .role(user.role())
                .tenantId(tenant == null ? null : tenant.value())
                .sessionId(user.sessionId())
                .loginStateVersion(user.accountStatusVersion())
                .build();
    }

    WebConnectionResponse.Registered registered(WebConnectionResult result);

    WebConnectionResponse.Polled polled(WebConnectionResult result);

    WebConnectionResponse.Popup popup(WebConnectionResult.Popup popup);
}
