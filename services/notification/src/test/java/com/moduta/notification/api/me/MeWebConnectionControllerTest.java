package com.moduta.notification.api.me;

import static com.moduta.common.core.http.ModutaHeaders.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.notification.api.me.mapper.MeWebConnectionApiMapperImpl;
import com.moduta.notification.application.popup.*;
import com.moduta.notification.application.popup.dto.*;
import com.moduta.notification.config.NotificationConfiguration;
import com.moduta.notification.config.WebConnectionProperties;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/** F-NTF-03 알림 저장 및 전송 */
@WebMvcTest(
        controllers = MeWebConnectionController.class,
        properties = {
            "moduta.notification.web.poll-interval-seconds=7",
            "moduta.notification.web.idle-timeout-seconds=42"
        })
@Import({NotificationConfiguration.class, MeWebConnectionApiMapperImpl.class})
class MeWebConnectionControllerTest {
    private static final String PATH = "/me/notification/web-connections";

    @Autowired
    MockMvc mvc;

    @Autowired
    WebConnectionProperties settings;

    @MockitoBean
    ManageWebConnection connections;

    @MockitoBean
    ConfirmPopupDelivery confirm;

    @Test
    @DisplayName("API-NTF-09 F-NTF-03 등록은 변경한 주기·기한을 반환하고 로그인 당시 계정 버전만 전달한다")
    void registration() throws Exception {
        when(connections.execute(any()))
                .thenReturn(WebConnectionResult.builder()
                        .connectionId("c")
                        .popupEnabled(true)
                        .pollIntervalSeconds(settings.pollIntervalSeconds())
                        .idleTimeoutSeconds(settings.idleTimeoutSeconds())
                        .popups(List.of())
                        .build());
        mvc.perform(post(PATH)
                        .with(fromGateway()
                                .user(BILLING_OPERATOR, "operator")
                                .header(SESSION_ID, "s")
                                .header(SESSION_VERSION, "99")
                                .header(ACCOUNT_STATUS_VERSION, "7")))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                {"data":{"connectionId":"c","isPopupEnabled":true,"pollIntervalSeconds":7,"idleTimeoutSeconds":42}}
                """, JsonCompareMode.STRICT));
        var captured = ArgumentCaptor.forClass(WebConnectionCommand.class);
        verify(connections).execute(captured.capture());
        var c = captured.getValue();
        assertThat(c.getLoginStateVersion()).isEqualTo(7);
        assertThat(c.getAccountId()).isEqualTo("operator");
        assertThat(c.getSessionId()).isEqualTo("s");
        assertThat(c.getTenantId()).isNull();
        assertThat(c.getConnectionId()).isNull();
    }

    @Test
    @DisplayName("API-NTF-10 F-NTF-03 대기 목록이 없으면 빈 배열을 반환하고 접수 기록을 만들지 않는다")
    void empty() throws Exception {
        when(connections.execute(any()))
                .thenReturn(WebConnectionResult.builder()
                        .connectionId("c")
                        .popupEnabled(true)
                        .popups(List.of())
                        .build());
        mvc.perform(get(PATH + "/c/popups")
                        .with(fromGateway().user(CENTRAL_MASTER, "admin").header(SESSION_ID, "s")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"isPopupEnabled":true,"popups":[]}}
                """, JsonCompareMode.STRICT));
        verifyNoInteractions(confirm);
    }

    @Test
    @DisplayName("API-NTF-09·10 D-GWY-26 내부 인증 없는 직접 요청은 신뢰 헤더를 사용하지 않는다")
    void unauthenticated() throws Exception {
        mvc.perform(post(PATH).header(USER_ID, "other").header(USER_ROLE, "CENTRAL_MASTER"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/c/popups").header(USER_ID, "other").header(USER_ROLE, "CENTRAL_MASTER"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(connections, confirm);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP/1.0", "HTTP/2.0", "HTTP/3.0"})
    @DisplayName("API-NTF-10 HTTP/1.1 외에는 팝업이 있어도 Connection 헤더를 추가하지 않는다")
    void otherProtocols(String protocol) throws Exception {
        var popup = WebConnectionResult.Popup.builder().title("통신 장애").build();
        var result = WebConnectionResult.builder()
                .popupEnabled(true)
                .popups(List.of(popup))
                .build();
        when(connections.execute(any())).thenReturn(result);
        mvc.perform(get(PATH + "/c/popups")
                        .with(fromGateway().user(CENTRAL_MASTER, "admin").header(SESSION_ID, "s"))
                        .with(request -> {
                            request.setProtocol(protocol);
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Connection"))
                .andExpect(jsonPath("$.data.popups[0].title").value("통신 장애"));
        verify(confirm).execute(result);
    }
}
