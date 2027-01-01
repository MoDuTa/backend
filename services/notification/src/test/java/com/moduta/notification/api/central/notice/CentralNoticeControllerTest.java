package com.moduta.notification.api.central.notice;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.notification.api.central.notice.mapper.CentralNoticeApiMapperImpl;
import com.moduta.notification.application.notice.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** F-NTF-05 공지 게시·열람·삭제 */
@WebMvcTest(CentralNoticeController.class)
@Import(CentralNoticeApiMapperImpl.class)
class CentralNoticeControllerTest {
    private static final String PATH = "/central/notification/notices";
    private static final String GENERAL = """
        {"noticeType":"GENERAL","title":"점검","body":"안내"}
        """;

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PostNotice postNotice;

    @MockitoBean
    RemoveNotice removeNotice;

    @MockitoBean
    IdempotentExecutor idempotent;

    private void denied(TrustedRequests user, int code) throws Exception {
        var posting = mvc.perform(post(PATH)
                        .with(user.idempotencyKey("key"))
                        .contentType("application/json")
                        .content(GENERAL))
                .andExpect(status().is(code));
        var deleting = mvc.perform(
                        delete(PATH + "/0193d4e7-1da0-7fa4-a501-f4c7b1637201").with(user))
                .andExpect(status().is(code));
        if (code == 403) {
            posting.andExpect(jsonPath("$.code").value("NTF_ROLE_NOT_ALLOWED"));
            deleting.andExpect(jsonPath("$.code").value("NTF_ROLE_NOT_ALLOWED"));
        }
        verifyNoInteractions(postNotice, removeNotice, idempotent);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = "CENTRAL_MASTER", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("API-NTF-13·14 D-NTF-50 중앙 MASTER 외에는 재요청도 거절한다")
    void roles(UserRole role) throws Exception {
        denied(fromGateway().user(role, "actor").header("X-Session-ID", "s"), 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FIRST_CHANGE_RESTRICTED", "READY_CHECK_PENDING", "PROCESSING_RESTRICTED", "UNKNOWN"})
    @DisplayName("API-NTF-13·14 제한 세션으로 게시·삭제할 수 없다")
    void restricted(String type) throws Exception {
        denied(
                fromGateway()
                        .user(CENTRAL_MASTER, "master")
                        .header("X-Session-ID", "s")
                        .header("X-Session-Type", type),
                403);
    }

    @Test
    @DisplayName("API-NTF-13·14 미로그인과 세션 번호 누락을 거절한다")
    void missingSession() throws Exception {
        denied(fromGateway(), 401);
        denied(fromGateway().user(CENTRAL_MASTER, "actor"), 403);
    }

    @Test
    @DisplayName("API-NTF-13·14 멱등 키 누락·길이 초과와 UUIDv7이 아닌 공지 번호를 거절한다")
    void invalidKey() throws Exception {
        var user = fromGateway().user(CENTRAL_MASTER, "master").header("X-Session-ID", "s");
        mvc.perform(post(PATH).with(user).contentType("application/json").content(GENERAL))
                .andExpect(status().isBadRequest());
        mvc.perform(post(PATH)
                        .with(user.idempotencyKey("k".repeat(81)))
                        .contentType("application/json")
                        .content(GENERAL))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(PATH + "/0193d4e7-1da0-4fa4-a501-f4c7b1637201").with(user))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(postNotice, removeNotice, idempotent);
    }
}
