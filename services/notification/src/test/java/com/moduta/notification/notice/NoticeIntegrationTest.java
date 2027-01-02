package com.moduta.notification.notice;

import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.*;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-05 공지 게시·열람·삭제 */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class NoticeIntegrationTest {
    private static final String PATH = "/me/notification/notices";
    private static final String LOCAL = """
            {"tenantIds":["001","002"],"roles":[]}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    private static String id(int no) {
        return "0193d4e7-1da0-7fa4-a501-%012d".formatted(no);
    }

    private TrustedRequests viewer(UserRole role, String tenant) {
        var user = fromGateway().user(role, "reader");
        return switch (role) {
            case DRIVER, TENANT_MASTER, TENANT_GENERAL -> user.userTenant(new TenantId(tenant));
            default -> user;
        };
    }

    private void post(int no, String type, String audience) {
        jdbc.sql("""
                INSERT INTO notice(notice_id,notice_type,title,body,audience,posted_at,status)
                VALUES (?, ?, '제목', '본문', ?::jsonb, '2025-12-01 10:00:00.123456+09', 'POSTED')
                """).params(id(no), type, audience).update();
    }

    private ResultActions list(TrustedRequests user, String query) throws Exception {
        return mvc.perform(get(PATH + query).with(user));
    }

    private ResultActions detail(TrustedRequests user, int no) throws Exception {
        return mvc.perform(get(PATH + "/" + id(no)).with(user));
    }

    private void hidden(TrustedRequests user, int no, String error) throws Exception {
        detail(user, no)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(error))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(content().string(not(containsString("제목"))))
                .andExpect(content().string(not(containsString("본문"))));
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = "ACCOUNT_OPERATOR", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("API-NTF-11·12 F-NTF-05 A1·E3 여덟 역할 모두 지정 역할만 열람하며 개인 발송 이력은 필요 없다")
    void audience(UserRole role) throws Exception {
        var user = viewer(role, "001");
        post(1, "GENERAL", "{}");
        post(2, "GENERAL", "{\"roles\":[\"" + role.name() + "\"]}");
        post(3, "IMPORTANT", "{\"roles\":[\"DRIVER\"],\"tenantIds\":[\"001\"]}");
        list(user, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(role == DRIVER ? 3 : 2))
                .andExpect(jsonPath("$.data[0].tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].tenantIds", empty()))
                .andExpect(jsonPath("$.data[1].noticeId").value(id(2)))
                .andExpect(jsonPath("$.data[1].body").doesNotHaveJsonPath());
        detail(user, 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("본문"));
        if (role == DRIVER)
            detail(user, 3)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value("001"));
        else hidden(user, 3, "NTF_NOTICE_NOT_FOUND");
    }

    @ParameterizedTest
    @EnumSource(
            value = UserRole.class,
            names = {"DRIVER", "TENANT_MASTER", "TENANT_GENERAL"})
    @DisplayName("API-NTF-11·12 F-NTF-05 A1·E1·E3 소속 지역만 허용하고 삭제 여부도 다른 지역에는 숨긴다")
    void local(UserRole role) throws Exception {
        post(1, "GENERAL", LOCAL);
        var allowed = viewer(role, "002");
        var outside = viewer(role, "003");
        list(allowed, "").andExpect(jsonPath("$.data[0].tenantIds", contains("001", "002")));
        detail(allowed, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data.tenantIds", contains("001", "002")));
        list(outside, "").andExpect(jsonPath("$.data").isEmpty());
        hidden(outside, 1, "NTF_NOTICE_NOT_FOUND");
        list(allowed, "?tenantId=002")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        list(fromGateway().user(role, "reader"), "").andExpect(status().isBadRequest());
        remove(1);
        list(allowed, "").andExpect(jsonPath("$.data").isEmpty());
        hidden(allowed, 1, "NTF_NOTICE_REMOVED");
        hidden(outside, 1, "NTF_NOTICE_NOT_FOUND");
        hidden(allowed, 999, "NTF_NOTICE_NOT_FOUND");
    }

    @ParameterizedTest
    @EnumSource(
            value = UserRole.class,
            names = {"CITIZEN", "ROOT", "BILLING_OPERATOR", "CENTRAL_GENERAL", "CENTRAL_MASTER"})
    @DisplayName("API-NTF-11 F-NTF-05 A1 지역 필터는 전국 공지를 제외하고 지정 지역과 종류를 함께 확인한다")
    void filter(UserRole role) throws Exception {
        var user = viewer(role, "001");
        post(1, "GENERAL", "{}");
        post(2, "GENERAL", LOCAL);
        post(3, "GENERAL", "{\"tenantIds\":[\"003\"]}");
        list(user, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3));
        list(user, "?tenantId=002&noticeType=GENERAL&size=50")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(50))
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(2))));
        list(user, "?noticeType=TERMS").andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("API-NTF-11·12 F-NTF-05 A1 중복된 지역을 한 번만 세어 단일 지역과 복수 지역을 구분한다")
    void distinctRegions() throws Exception {
        post(1, "GENERAL", """
                {"tenantIds":["001","001"]}
                """);
        post(2, "GENERAL", """
                {"tenantIds":["001","002","001"]}
                """);
        var user = viewer(DRIVER, "001");
        list(user, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data[0].tenantIds", contains("001")))
                .andExpect(jsonPath("$.data[1].tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data[1].tenantIds", contains("001", "002")));
        detail(user, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.tenantIds", contains("001")));
        detail(user, 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data.tenantIds", contains("001", "002")));
        jdbc.sql("UPDATE notice SET tenant_id='001' WHERE notice_id=?")
                .param(id(1))
                .update();
        detail(user, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"));
    }

    @Test
    @DisplayName("API-NTF-11·12 F-NTF-05 A1·E3 운영 공지의 단일 지역 번호가 대상에 포함되면 지정한 모든 지역에서 열람한다")
    void storedTenantAmongRegions() throws Exception {
        post(1, "GENERAL", LOCAL);
        jdbc.sql("UPDATE notice SET tenant_id='001' WHERE notice_id=?")
                .param(id(1))
                .update();
        for (String tenant : List.of("001", "002")) {
            var user = viewer(DRIVER, tenant);
            list(user, "")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[*].noticeId", contains(id(1))))
                    .andExpect(jsonPath("$.data[0].tenantIds", contains("001", "002")));
            detail(user, 1)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.tenantId").value(nullValue()))
                    .andExpect(jsonPath("$.data.tenantIds", contains("001", "002")));
        }
        list(viewer(ROOT, "001"), "?tenantId=002").andExpect(jsonPath("$.data[*].noticeId", contains(id(1))));
        hidden(viewer(DRIVER, "003"), 1, "NTF_NOTICE_NOT_FOUND");
        hidden(viewer(ACCOUNT_OPERATOR, "001"), 1, "NTF_NOTICE_NOT_FOUND");
    }

    @Test
    @DisplayName("API-NTF-11·12 F-NTF-05 A1·E1·E3 D-NTF-54 account 운영 담당자는 전체 공지만 열람하고 지역 필터는 쓸 수 없다")
    void accountOperatorScope() throws Exception {
        var user = viewer(ACCOUNT_OPERATOR, "001");
        post(1, "GENERAL", "{}");
        post(2, "GENERAL", """
                {"roles":["ACCOUNT_OPERATOR"],"tenantIds":[]}
                """);
        post(3, "GENERAL", LOCAL);
        post(4, "GENERAL", """
                {"roles":["ACCOUNT_OPERATOR"],"tenantIds":["001"]}
                """);
        post(5, "GENERAL", """
                {"roles":["ROOT"]}
                """);
        list(user, "").andExpect(status().isOk()).andExpect(jsonPath("$.data[*].noticeId", contains(id(1))));
        detail(user, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data.tenantIds", empty()))
                .andExpect(jsonPath("$.data.body").value("본문"));
        for (int no = 2; no <= 5; no++) hidden(user, no, "NTF_NOTICE_NOT_FOUND");
        list(user, "?tenantId=001")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        remove(1);
        remove(2);
        remove(3);
        list(user, "").andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        hidden(user, 1, "NTF_NOTICE_REMOVED");
        hidden(user, 2, "NTF_NOTICE_NOT_FOUND");
        hidden(user, 3, "NTF_NOTICE_NOT_FOUND");
    }

    @Test
    @DisplayName("API-NTF-11·12 D-NTF-54 전체 공지만 쪽 크기에 포함하고 지역 정책은 마지막 쪽에서도 숨긴다")
    void accountOperatorCursor() throws Exception {
        var user = viewer(ACCOUNT_OPERATOR, "001");
        post(1, "GENERAL", LOCAL);
        post(2, "GENERAL", """
                {"roles":[],"tenantIds":[]}
                """);
        post(3, "GENERAL", """
                {"roles":["ACCOUNT_OPERATOR"]}
                """);
        post(4, "GENERAL", "{}");
        publish(5, 1, true);
        publish(6, 1, false);
        var first = list(user, "?size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(2), id(4))))
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andReturn();
        var cursor = json.readTree(first.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        list(user, "?size=2&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(5))))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
        list(viewer(ROOT, "001"), "?size=2&cursor=" + cursor)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        detail(user, 2).andExpect(status().isOk());
        detail(user, 5)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeType").value("TERMS"));
        hidden(user, 6, "NTF_NOTICE_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"4714-11-24 00:00:00+00 BC", "294276-12-31 23:59:59.999999+00"})
    @DisplayName("API-NTF-11 PostgreSQL 양 끝 시각의 커서로 같은 시각의 다음 공지를 조회한다")
    void cursorBoundary(String postedAt) throws Exception {
        post(1, "GENERAL", "{}");
        post(2, "GENERAL", "{}");
        jdbc.sql("UPDATE notice SET posted_at = CAST(? AS timestamptz)")
                .param(postedAt)
                .update();
        var user = viewer(CITIZEN, "001");
        var first = list(user, "?size=1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(1))))
                .andReturn();
        var cursor = json.readTree(first.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        list(user, "?size=1&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(2))));
    }

    @Test
    @DisplayName("API-NTF-11 미정의 쿼리는 목록과 다음 쪽의 조건에서 제외하고 소속 변경은 거절한다")
    void extraQuery() throws Exception {
        var user = viewer(DRIVER, "001");
        post(1, "GENERAL", LOCAL);
        post(2, "GENERAL", LOCAL);
        post(3, "GENERAL", "{\"tenantIds\":[\"003\"]}");
        list(user, "?_=1").andExpect(status().isOk()).andExpect(jsonPath("$.data[*].noticeId", contains(id(1), id(2))));
        var first = list(user, "?size=1&noticeType=GENERAL&_=1&extra=&extra=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(1))))
                .andReturn();
        var cursor = json.readTree(first.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        var next = "?size=1&noticeType=GENERAL&cursor=" + cursor;
        list(user, next).andExpect(status().isOk()).andExpect(jsonPath("$.data[*].noticeId", contains(id(2))));
        list(viewer(DRIVER, "002"), next)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
    }

    @Test
    @DisplayName("API-NTF-11 F-NTF-05 A1 동시각 게시와 중간 삭제에도 누락·중복 없이 이동하고 커서 중복과 조건 변경을 거절한다")
    void cursor() throws Exception {
        var user = viewer(CITIZEN, "001");
        post(1, "GENERAL", "{\"roles\":[\"DRIVER\"]}");
        for (int i = 2; i <= 23; i++) post(i, "GENERAL", LOCAL);
        jdbc.sql("UPDATE notice SET posted_at=posted_at+interval '1 microsecond' WHERE notice_id=?")
                .param(id(23))
                .update();
        jdbc.sql("UPDATE notice SET posted_at=posted_at-interval '1 microsecond' WHERE notice_id=?")
                .param(id(21))
                .update();
        var result = list(user, "?tenantId=001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(20))
                .andExpect(jsonPath("$.data[0].noticeId").value(id(23)))
                .andExpect(jsonPath("$.data[19].noticeId").value(id(20)))
                .andExpect(jsonPath("$.page.size").value(20))
                .andReturn();
        var cursor = json.readTree(result.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        remove(20);
        list(user, "?tenantId=001&cursor=" + cursor)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].noticeId", contains(id(22), id(21))))
                .andExpect(jsonPath("$.page.nextCursor").value(nullValue()));
        list(user, "?tenantId=001&cursor=" + cursor + "&cursor=" + cursor)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        for (String changed : List.of("tenantId=002", "tenantId=001&noticeType=GENERAL")) {
            list(user, "?" + changed + "&cursor=" + cursor)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"));
        }
        list(viewer(ROOT, "001"), "?tenantId=001&cursor=" + cursor).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("API-NTF-11·12 NF-NTF-29 14일이 지난 공지도 조회하고 연결된 개인 알림의 안 읽은 건수는 유지한다")
    void inbox() throws Exception {
        post(1, "IMPORTANT", "{\"roles\":[\"CITIZEN\"],\"tenantIds\":[]}");
        jdbc.sql("""
            INSERT INTO send_request(request_id, source_service, kind, cause_id, target_type, target_id,
                notice_id, occurred_at, requested_at, priority, payload)
            VALUES ('request','NOTIFICATION','IMPORTANT_NOTICE','cause','APP','reader',?,now(),now(),'BULK','{}')
            """).param(id(1)).update();
        jdbc.sql("""
            INSERT INTO inbox_item(notification_id,request_id,title,body,received_at)
            VALUES ('inbox','request','알림','개인 알림',now())
            """).update();
        var user = viewer(CITIZEN, "001");
        assertThat(unread()).isEqualTo(1);
        list(user, "?noticeType=IMPORTANT")
                .andExpect(jsonPath("$.data[0].noticeId").value(id(1)));
        detail(user, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postedAt").value("2025-12-01T10:00:00.123456+09:00"));
        assertThat(unread()).isEqualTo(1);
    }

    private int unread() {
        return jdbc.sql("""
            SELECT count(*) FROM inbox_item i JOIN send_request s USING (request_id)
            LEFT JOIN read_receipt r ON r.notification_id=i.notification_id AND r.account_id='reader'
            WHERE s.target_id='reader' AND r.read_at IS NULL AND i.received_at>now()-interval '14 days'
            """).query(Integer.class).single();
    }

    private void remove(int no) {
        jdbc.sql("UPDATE notice SET status='REMOVED', removed_at=posted_at+interval '1 day' WHERE notice_id=?")
                .param(id(no))
                .update();
    }

    private void publish(int no, int change, boolean terms) {
        String reservation = terms ? "terms" : "policy";
        String tenant = terms ? null : "001";
        jdbc.sql("""
            INSERT INTO policy_receipt(reservation_id,version_id,change_no,action,tenant_id,result)
            VALUES (?,?,?,?,?,'PENDING')
            """)
                .params(reservation, id(no + 100), change, change == 1 ? "PUBLISH" : "REPLACE", tenant)
                .update();
        jdbc.sql("""
            INSERT INTO notice(notice_id,notice_type,tenant_id,title,body,audience,posted_at,status,
                reservation_id,version_id,change_no,effective_at,document_ref)
            VALUES (?,?,?,'제목','변경 요약','{}','2025-12-01 10:00+09','POSTED',?,?,?,'2099-01-01 00:00+09',?)
            """)
                .params(
                        id(no),
                        terms ? "TERMS" : "POLICY",
                        tenant,
                        reservation,
                        id(no + 100),
                        change,
                        "/policy/documents/" + id(no + 100))
                .update();
        jdbc.sql("UPDATE policy_receipt SET notice_id=?, result='DONE', processed_at=now() WHERE version_id=?")
                .params(id(no), id(no + 100))
                .update();
    }

    @Test
    @DisplayName("API-NTF-11·12 NF-NTF-12 정책 예약 교체·취소 후 이전 링크는 종료되고 약관과 정책 원문은 구별한다")
    void policy() throws Exception {
        publish(1, 1, true);
        publish(2, 1, false);
        var local = viewer(DRIVER, "001");
        var outside = viewer(DRIVER, "002");
        list(local, "")
                .andExpect(jsonPath("$.data[*].noticeType", contains("TERMS", "POLICY")))
                .andExpect(jsonPath("$.data[0].tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].tenantIds", empty()))
                .andExpect(jsonPath("$.data[1].tenantId").value("001"))
                .andExpect(jsonPath("$.data[1].tenantIds", contains("001")));
        list(outside, "").andExpect(jsonPath("$.data[*].noticeType", contains("TERMS")));
        list(viewer(ROOT, "001"), "?tenantId=001").andExpect(jsonPath("$.data[*].noticeType", contains("POLICY")));
        detail(local, 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.tenantIds", contains("001")))
                .andExpect(jsonPath("$.data.body").value("변경 요약"))
                .andExpect(jsonPath("$.data.effectiveAt").value("2099-01-01T00:00:00+09:00"))
                .andExpect(jsonPath("$.data.versionId").value(id(102)))
                .andExpect(jsonPath("$.data.documentRef").value("/policy/documents/" + id(102)));
        remove(2);
        publish(3, 2, false);
        hidden(local, 2, "NTF_NOTICE_REMOVED");
        hidden(outside, 2, "NTF_NOTICE_NOT_FOUND");
        list(local, "?noticeType=POLICY").andExpect(jsonPath("$.data[*].noticeId", contains(id(3))));
        remove(3);
        jdbc.sql("""
                INSERT INTO policy_receipt(reservation_id,version_id,change_no,action,tenant_id,result,processed_at)
                VALUES ('policy',?,3,'REMOVE','001','DONE',now())
                """).param(id(103)).update();
        hidden(local, 3, "NTF_NOTICE_REMOVED");
        list(local, "").andExpect(jsonPath("$.data[*].noticeId", contains(id(1))));
        detail(outside, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data.tenantIds", empty()))
                .andExpect(jsonPath("$.data.versionId").value(id(101)));
    }
}
