package com.moduta.notification.api.me;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.notification.api.me.dto.*;
import com.moduta.notification.api.me.mapper.MeWebPreferenceApiMapper;
import com.moduta.notification.application.preference.ManageWebPreference;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** F-NTF-01 알림 수신 설정 */
@RestController
@RequestMapping("/me/notification/web-preference")
@RequiredArgsConstructor
public class MeWebPreferenceController {
    private final ManageWebPreference preferences;
    private final MeWebPreferenceApiMapper mapper;

    /** API-NTF-04 웹 팝업 설정 조회 */
    @GetMapping
    public ApiResponse<WebPreferenceResponse> getWebPreference(CurrentUser user) {
        return ApiResponse.of(mapper.toResponse(preferences.execute(mapper.toCommand(user))));
    }

    /** API-NTF-05 웹 팝업 설정 변경 */
    @PutMapping
    public ApiResponse<WebPreferenceResponse> saveWebPreference(
            CurrentUser user, @RequestBody @Valid WebPreferenceRequest request) {
        return ApiResponse.of(mapper.toResponse(preferences.execute(mapper.toCommand(user, request))));
    }
}
