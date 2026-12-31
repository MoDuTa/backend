package com.moduta.notification.application.preference.dto;

import lombok.*;

/** F-NTF-01 알림 수신 설정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WebPreferenceResult {
    private final boolean popupEnabled;
    private final boolean defaultPreference;
}
