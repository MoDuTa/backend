package com.moduta.notification.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.*;
import com.moduta.notification.api.me.mapper.MePreferenceApiMapper;
import com.moduta.notification.application.preference.ManageAppPreference;
import com.moduta.notification.application.preference.dto.AppPreferenceCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-NTF-01 알림 수신 설정 */
@RestController
@RequestMapping("/me/notification")
@RequiredArgsConstructor
public class AppPreferenceController {
    private final ManageAppPreference preferences;
    private final MePreferenceApiMapper mapper;

    /** API-NTF-01 앱 수신 선택과 등록 상태 조회 */
    @GetMapping("/app-preference")
    public ApiResponse<AppPreferenceResponse.Status> view(
            CurrentUser user, @RequestParam @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\x00]+") String deviceId) {
        var command = AppPreferenceCommand.builder()
                .action(AppPreferenceCommand.Action.VIEW)
                .accountId(user.userId())
                .sessionId(user.sessionId())
                .expiresAt(user.sessionAbsoluteExpiresAt())
                .deviceId(deviceId)
                .build();
        return ApiResponse.of(mapper.status(preferences.execute(command)));
    }

    /** API-NTF-02 앱 수신 선택 저장 */
    @PutMapping("/app-preference")
    public ApiResponse<AppPreferenceResponse.Saved> save(
            CurrentUser user, @RequestBody @Valid AppPreferenceRequest.Save request) {
        return ApiResponse.of(mapper.saved(preferences.execute(mapper.toCommand(user, request))));
    }

    /** API-NTF-03 기기 등록·갱신 */
    @PutMapping("/push-registration")
    public ApiResponse<AppPreferenceResponse.Registration> register(
            CurrentUser user, @RequestBody @Valid AppPreferenceRequest.Register request) {
        return ApiResponse.of(mapper.registration(preferences.execute(mapper.toCommand(user, request))));
    }
}
