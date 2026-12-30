package com.moduta.notification.api.me.dto;

import jakarta.validation.constraints.*;
import lombok.*;
import org.jspecify.annotations.Nullable;

/** F-NTF-01 알림 수신 설정 */
public final class AppPreferenceRequest {
    private AppPreferenceRequest() {}

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Save {
        @NotBlank
        @Size(max = 200)
        @Pattern(regexp = "[^\\x00]+")
        private String deviceId = "";

        @NotNull
        @Pattern(regexp = "ON|OFF")
        private String choice = "";

        @NotNull
        @Pattern(regexp = "GRANTED|DENIED|UNKNOWN")
        private String osPermission = "";

        @Min(1)
        @Max(9007199254740991L)
        private long revision;
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Register {
        @NotBlank
        @Size(max = 200)
        @Pattern(regexp = "[^\\x00]+")
        private String deviceId = "";

        @NotNull
        @Pattern(regexp = "GRANTED|DENIED")
        private String osPermission = "";

        @Size(max = 4096)
        @Pattern(regexp = "(?s).*\\S.*")
        private @Nullable String pushToken;

        @Min(1)
        @Max(9007199254740991L)
        private long revision;
    }
}
