package com.moduta.notification.api.me.notice;

import static com.moduta.common.core.user.UserRole.CITIZEN;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.web.page.CursorCodec;
import com.moduta.notification.api.me.notice.mapper.MeNoticeApiMapperImpl;
import com.moduta.notification.application.notice.ReadNotices;
import com.moduta.notification.application.notice.dto.NoticeCommand.NoticeKey;
import java.time.OffsetDateTime;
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

    @Autowired
    CursorCodec cursors;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "-4713-11-23T23:59:59.999999Z",
                "-4713-11-24T08:59:59.999999+09:00",
                "+294277-01-01T00:00:00Z",
                "+294276-12-31T23:59:59.999999001Z"
            })
    @DisplayName("API-NTF-11 게시 시각이 PostgreSQL 범위를 벗어나면 조회 전에 커서를 거절한다")
    void invalidCursorTime(String postedAt) throws Exception {
        var key = new NoticeKey(OffsetDateTime.parse(postedAt), "0193d4e7-1da0-7fa4-a501-f4c7b1637201");
        var cursor = cursors.encode(key, "API-NTF-11", CITIZEN, null, null, null);
        mvc.perform(get(PATH).param("cursor", cursor).with(fromGateway().user(CITIZEN, "reader")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        verifyNoInteractions(notices);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "?size=0",
                "?size=51",
                "?size=-1",
                "?size=1.5",
                "?size=",
                "?size=1&size=2",
                "?_=1&size=51",
                "?_=1&tenantId=001&tenantId=001",
                "?_=1&noticeType=GENERAL&noticeType=IMPORTANT",
                "?_=1&noticeType=general",
                "?_=1&cursor=bad&cursor=bad",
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
    @ValueSource(strings = {"size", "tenantId", "noticeType", "cursor"})
    @DisplayName("API-NTF-11 미정의 쿼리가 있어도 정의된 쿼리의 공백 값은 거절한다")
    void blankQuery(String name) throws Exception {
        mvc.perform(get(PATH + "?_=1").param(name, " ").with(fromGateway().user(CITIZEN, "reader")))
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
