package com.moduta.notification.api.me;

import static com.moduta.common.core.http.ModutaHeaders.ACCOUNT_STATUS_VERSION;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.mockito.Mockito.*;
import static org.springframework.test.json.JsonCompareMode.STRICT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.notification.api.me.mapper.MeWebPreferenceApiMapperImpl;
import com.moduta.notification.application.preference.ManageWebPreference;
import com.moduta.notification.application.preference.dto.WebPreferenceResult;
import com.moduta.notification.config.NotificationConfiguration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** F-NTF-01 알림 수신 설정 */
@WebMvcTest(MeWebPreferenceController.class)
@ActiveProfiles("test")
@Import({NotificationConfiguration.class, MeWebPreferenceApiMapperImpl.class})
class MeWebPreferenceControllerTest {
    private static final String PATH = "/me/notification/web-preference";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ManageWebPreference preferences;

    @Test
    @DisplayName("API-NTF-04 F-NTF-01 A2 조회는 Gateway가 전달한 본인 계정에 한해 기본값을 반환한다")
    void viewsOwnPreference() throws Exception {
        when(preferences.execute(any()))
                .thenReturn(WebPreferenceResult.builder()
                        .popupEnabled(true)
                        .defaultPreference(true)
                        .build());
        mvc.perform(get(PATH).with(fromGateway().user(CENTRAL_GENERAL, "admin")).param("accountId", "other"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"isPopupEnabled":true,"isDefault":true}}
                        """, STRICT));
        verify(preferences).execute(argThat(c -> c.getAccountId().equals("admin") && c.getPopupEnabled() == null));
    }

    @Test
    @DisplayName("API-NTF-05 F-NTF-01 A2 청구 담당자의 계정과 상태 버전은 신뢰 헤더만 사용한다")
    void savesWithTrustedIdentity() throws Exception {
        when(preferences.execute(any()))
                .thenReturn(WebPreferenceResult.builder()
                        .popupEnabled(false)
                        .defaultPreference(false)
                        .build());
        mvc.perform(put(PATH)
                        .with(fromGateway().user(BILLING_OPERATOR, "operator").header(ACCOUNT_STATUS_VERSION, "7"))
                        .contentType("application/json")
                        .content("""
                                {"isPopupEnabled":false,"accountId":"other","accountStatusVersion":9}
                                """))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"isPopupEnabled":false,"isDefault":false}}
                        """, STRICT));
        verify(preferences)
                .execute(argThat(c -> c.getAccountId().equals("operator")
                        && c.getRole() == BILLING_OPERATOR
                        && c.getAccountStatusVersion() == 7L
                        && Boolean.FALSE.equals(c.getPopupEnabled())));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "null",
                "{}",
                "{\"popupEnabled\":true}",
                "{\"isPopupEnabled\":null}",
                "{\"isPopupEnabled\":\"true\"}",
                "{\"isPopupEnabled\":\"false\"}",
                "{\"isPopupEnabled\":1}",
                "{\"isPopupEnabled\":0}",
                "{\"isPopupEnabled\":[]}",
                "{\"isPopupEnabled\":{}}"
            })
    @DisplayName("API-NTF-05 F-NTF-01 A2 설정값이 없거나 JSON 불리언이 아니면 저장하지 않는다")
    void rejectsInvalidBody(String body) throws Exception {
        mvc.perform(put(PATH)
                        .with(fromGateway().user(CENTRAL_MASTER, "admin"))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        verifyNoInteractions(preferences);
    }
}
