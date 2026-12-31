package com.moduta.notification.api.me.notice;

import static com.moduta.common.core.user.UserRole.CITIZEN;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.notification.api.me.notice.mapper.MeNoticeApiMapperImpl;
import com.moduta.notification.application.notice.ReadNotices;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** F-NTF-05 공지 게시·열람·삭제 */
@WebMvcTest(MeNoticeController.class)
@Import(MeNoticeApiMapperImpl.class)
class MeNoticeControllerTest {
    private static final String PATH = "/me/notification/notices";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ReadNotices notices;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "?size=0",
                "?size=51",
                "?size=-1",
                "?size=1.5",
                "?size=",
                "?size=1&size=2",
                "?tenantId=000",
                "?tenantId=1",
                "?tenantId=ABC",
                "?tenantId=",
                "?noticeType=LOCAL",
                "?noticeType=",
                "?cursor=bad",
                "?cursor=",
                "/bad",
                "/0193d4e7-1da0-4fa4-a501-f4c7b1637201"
            })
    @DisplayName("API-NTF-11·12 잘못된 크기·종류·지역·커서·공지 번호는 조회 전에 400으로 거절한다")
    void invalid(String suffix) throws Exception {
        mvc.perform(get(PATH + suffix).with(fromGateway().user(CITIZEN, "reader")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        verifyNoInteractions(notices);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/0193d4e7-1da0-7fa4-a501-f4c7b1637201"})
    @DisplayName("API-NTF-11·12 F-NTF-05 E3 로그인 정보가 없으면 목록과 직접 링크 모두 열지 않는다")
    void anonymous(String suffix) throws Exception {
        mvc.perform(get(PATH + suffix).with(fromGateway()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data").doesNotExist());
        verifyNoInteractions(notices);
    }
}
