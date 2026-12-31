package com.moduta.notification.application.preference.dto;

import com.moduta.common.core.user.UserRole;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-01 알림 수신 설정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WebPreferenceCommand {
    private final String accountId;
    private final UserRole role;
    private final @Nullable Long accountStatusVersion;

    /** 조회할 때만 null이다. */
    private final @Nullable Boolean popupEnabled;
}
