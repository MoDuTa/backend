package com.moduta.notification.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

/** F-NTF-01 알림 수신 설정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WebPreferenceResponse {
    @JsonProperty("isPopupEnabled")
    private final boolean popupEnabled;

    @JsonProperty("isDefault")
    private final boolean defaultPreference;
}
