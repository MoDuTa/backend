package com.moduta.notification.api.me.inbox;

import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.response.PageSlice;
import com.moduta.notification.api.me.inbox.mapper.MeInboxApiMapperImpl;
import com.moduta.notification.application.inbox.CheckInbox;
import com.moduta.notification.application.inbox.dto.*;
import com.moduta.notification.config.NotificationConfiguration;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/** F-NTF-02 내 알림 확인 */
@WebMvcTest(MeInboxController.class)
@Import({MeInboxApiMapperImpl.class, NotificationConfiguration.class})
class MeInboxControllerTest {
    private static final String PATH = "/me/notification/notifications";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CheckInbox inbox;

    @Test
    @DisplayName("API-NTF-06 F-NTF-02 A2 빈 목록과 기본 크기 20, 최대 크기 50을 반환한다")
    void emptyPages() throws Exception {
        when(inbox.execute(any())).thenAnswer(call -> {
            InboxCommand c = call.getArgument(0);
            return InboxResult.builder()
                    .page(new PageSlice<>(List.of(), null, c.getSize()))
                    .build();
        });
        mvc.perform(get(PATH).with(fromGateway().user(CITIZEN, "me")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":[],"page":{"size":20,"nextCursor":null}}
                """, JsonCompareMode.STRICT));
        mvc.perform(get(PATH).with(fromGateway().user(DRIVER, "me")).param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(50));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "size=",
                "size=0",
                "size=-1",
                "size=51",
                "size=1.0",
                "size=large",
                "cursor=",
                "cursor=bad!",
                "cursor=e30",
                "tenantId=00",
                "tenantId=000",
                "tenantId=abc"
            })
    @DisplayName("API-NTF-06 크기·커서·지자체 번호가 잘못되면 400으로 거절한다")
    void invalidQuery(String query) throws Exception {
        String[] parts = query.split("=", 2);
        mvc.perform(get(PATH).with(fromGateway().user(CENTRAL_MASTER, "admin")).param(parts[0], parts[1]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        verifyNoInteractions(inbox);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bogus", "0193d4e7-1da0-4fa4-a501-f4c7b1637001", "0193d4e7-1da0-7fa4-c501-f4c7b1637001"})
    @DisplayName("API-NTF-08 UUIDv7 형식이 아니면 읽음 요청을 거절한다")
    void invalidId(String id) throws Exception {
        mvc.perform(post(PATH + "/{id}/reads", id).with(fromGateway().user(CITIZEN, "me")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        verifyNoInteractions(inbox);
    }

    @Test
    @DisplayName("API-NTF-07 F-NTF-02 A3 로그인한 계정의 건수만 반환한다")
    void count() throws Exception {
        when(inbox.execute(any()))
                .thenReturn(InboxResult.builder().unreadCount(3).build());
        mvc.perform(get(PATH + "/unread-count").with(fromGateway().user(CITIZEN, next())))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                {"data":{"unreadCount":3}}
                """, JsonCompareMode.STRICT));
    }
}
