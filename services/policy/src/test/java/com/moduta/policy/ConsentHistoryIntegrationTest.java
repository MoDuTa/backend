package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.consent.ClearSignupConsent;
import com.moduta.policy.application.consent.ReadConsentHistory;
import com.moduta.policy.application.consent.RecordConsent;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-03 내 가입 동의 이력 조회 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class ConsentHistoryIntegrationTest {
    private static final String URL = "/me/policy/consents";
    private static final String TERMS = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    private static final String LOCAL = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String CURRENT = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String FIRST = "0193d4e7-1da0-7fa4-a501-f4c7b1632013";
    private static final String LAST = "0193d4e7-1da0-7fa4-a501-f4c7b1632014";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @MockitoSpyBean
    JdbcClient jdbc;

    @Autowired
    RecordConsent record;

    @Autowired
    ClearSignupConsent clear;

    @Autowired
    ReadConsentHistory history;

    @Autowired
    TransactionTemplate tx;

    @BeforeEach
    void prepare() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no)
                VALUES ('001','같은시',1),('002','같은시',1)
                """).update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    effective_at,recorded_status,change_no)
                VALUES (?,null,'TERMS','INITIAL','가입 약관','최초',now()-interval '2 days','ACTIVE',1),
                       (?,'001','LOCAL','INITIAL','가입 정책','최초',now()-interval '2 days','ACTIVE',1),
                       ('other','002','LOCAL','INITIAL','재등록','최초',now(),'ACTIVE',1)
                """).params(TERMS, LOCAL).update();
    }

    private RecordConsent.Result signup(String account, String request) {
        jdbc.sql("""
                INSERT INTO presentation(presentation_id,flow_type,flow_id,presented_at,expires_at)
                VALUES (?,'PHONE',?,now(),now()+interval '30 minutes')
                """).params(request, request).update();
        jdbc.sql("""
                INSERT INTO presentation_item(presentation_id,version_id,tenant_id,item_code,is_required)
                VALUES (?,?,null,'TERMS',true),(?,?,null,'OPTIONAL',false),(?,?,'001','LOCAL_POLICY',true)
                """).params(request, TERMS, request, TERMS, request, LOCAL).update();
        return record.execute(new RecordConsent.Command(
                "PHONE",
                request,
                request,
                request,
                account,
                List.of(
                        new RecordConsent.Choice(TERMS, "TERMS", true),
                        new RecordConsent.Choice(TERMS, "OPTIONAL", false),
                        new RecordConsent.Choice(LOCAL, "LOCAL_POLICY", true))));
    }

    private ResultActions read(String account) throws Exception {
        return mvc.perform(get(URL).with(fromGateway().user(UserRole.CITIZEN, account)));
    }

    @Test
    @DisplayName("API-POL-05 로그인 정보나 내부 인증 없이 회원 번호를 보내도 조회할 수 없다")
    void requiresTrustedUser() throws Exception {
        mvc.perform(get(URL).param("userId", "a").with(fromGateway())).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).header("X-User-ID", "a")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("F-POL-03 다른 회원 번호와 신청 번호를 지정해도 본인의 기록만 신청별로 묶고 정리한 신청은 뺀다")
    void isolatesRecordedRequests() throws Exception {
        signup("a", "a-1");
        signup("b", "b-1");
        signup("a", "cleared");
        clear.execute(new ClearSignupConsent.Command("a", "cleared", "PHONE", "EXPIRED"));
        signup("a", "a-2");
        mvc.perform(get(URL).param("accountId", "b")
                        .param("userId", "b")
                        .param("signupRequestId", "b-1")
                        .with(fromGateway().user(UserRole.CITIZEN, "a")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].signupRequestId").value("a-2"))
                .andExpect(jsonPath("$.data[1].signupRequestId").value("a-1"))
                .andExpect(jsonPath("$.data[0].documents.length()").value(2))
                .andExpect(jsonPath("$.data[1].documents.length()").value(2));
        read("none")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("F-POL-03 약관의 지자체 필드는 null이고 미동의 항목과 최초 동의 시각, API-POL-02 원문 번호를 보존한다")
    void preservesTermsAndChoices() throws Exception {
        var saved = signup("a", "a-1");
        var response = read("a")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].documents[0].documentType").value("TERMS"))
                .andExpect(jsonPath("$.data[0].documents[0].tenantId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].documents[0].tenantName").value(nullValue()))
                .andExpect(jsonPath("$.data[0].documents[0].agreedVersionId").value(TERMS))
                .andExpect(jsonPath("$.data[0].documents[0].currentVersionId").value(TERMS))
                .andExpect(jsonPath("$.data[0].documents[0].plannedVersions").isEmpty())
                .andExpect(jsonPath("$.data[0].documents[0].items.length()").value(2))
                .andExpect(jsonPath("$.data[0].documents[0].items[0].itemCode").value("OPTIONAL"))
                .andExpect(jsonPath("$.data[0].documents[0].items[0].isAgreed").value(false))
                .andExpect(jsonPath("$.data[0].documents[0].items[1].isAgreed").value(true))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var agreedAt = OffsetDateTime.parse(
                json.readTree(response).at("/data/0/agreedAt").asString());
        assertThat(agreedAt.toInstant()).isEqualTo(saved.agreedAt());
        assertThat(agreedAt.getOffset().getTotalSeconds()).isEqualTo(9 * 3600);
        mvc.perform(get("/policy/documents/{id}", TERMS).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body").value("가입 약관"));
    }

    @Test
    @DisplayName("F-POL-03 동의 후 시행된 버전과 유효한 예약 전체를 구분하고 취소와 동명 지자체 예약은 뺀다")
    void separatesPlansByTenantAndEffectiveTime() throws Exception {
        signup("a", "a-1");
        jdbc.sql("""
                INSERT INTO reservation_scope(reservation_id,tenant_id)
                VALUES ('r1','001'),('r2','001'),('r3','001'),('r4','001'),('r5','002')
                """).update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    effective_at,recorded_status,change_no,reservation_id)
                VALUES (?,'001','LOCAL','GENERAL','현재','시행',now(),'PLANNED',2,'r1'),
                       (?,'001','LOCAL','GENERAL','나중','예약',now()+interval '30 days','PLANNED',3,'r2'),
                       (?,'001','LOCAL','GENERAL','먼저','예약',now()+interval '10 days','PLANNED',4,'r3'),
                       ('cancel','001','LOCAL','GENERAL','취소','예약',now()+interval '20 days','PLANNED',5,'r4'),
                       ('another','002','LOCAL','GENERAL','타 지역','예약',now()+interval '40 days','PLANNED',2,'r5')
                """).params(CURRENT, LAST, FIRST).update();
        jdbc.sql("""
                UPDATE document_version SET recorded_status='CANCELLED',cancelled_at=now(),cancel_reason='철회'
                WHERE version_id='cancel'
                """).update();
        var doc = "$.data[0].documents[1]";
        var response = read("a")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].documents.length()").value(2))
                .andExpect(jsonPath(doc + ".documentType").value("LOCAL"))
                .andExpect(jsonPath(doc + ".tenantId").value("001"))
                .andExpect(jsonPath(doc + ".tenantName").value("같은시"))
                .andExpect(jsonPath(doc + ".agreedVersionId").value(LOCAL))
                .andExpect(jsonPath(doc + ".currentVersionId").value(CURRENT))
                .andExpect(jsonPath(doc + ".items.length()").value(1))
                .andExpect(jsonPath(doc + ".items[0].itemCode").value("LOCAL_POLICY"))
                .andExpect(jsonPath(doc + ".plannedVersions.length()").value(2))
                .andExpect(jsonPath(doc + ".plannedVersions[0].versionId").value(FIRST))
                .andExpect(jsonPath(doc + ".plannedVersions[1].versionId").value(LAST))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var plans = json.readTree(response).at("/data/0/documents/1/plannedVersions");
        for (var plan : plans) {
            var expected = jdbc.sql("SELECT effective_at FROM document_version WHERE version_id=?")
                    .param(plan.path("versionId").asString())
                    .query(OffsetDateTime.class)
                    .single();
            assertThat(OffsetDateTime.parse(plan.path("effectiveAt").asString()).toInstant())
                    .isEqualTo(expected.toInstant());
        }
    }

    @Test
    @DisplayName("API-POL-05 종료 시각 정정 후 현재 버전이 없어도 동의한 원문은 남고 예정 목록은 빈 배열이다")
    void handlesNoCurrentVersion() throws Exception {
        signup("a", "a-1");
        jdbc.sql("""
                UPDATE tenant_snapshot SET ended_at=now()-interval '3 days',applied_no=2,latest_no=2,reconciled_at=now()
                WHERE tenant_id='001'
                """).update();
        read("a")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].documents[1].agreedVersionId").value(LOCAL))
                .andExpect(jsonPath("$.data[0].documents[1].currentVersionId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].documents[1].plannedVersions").isArray())
                .andExpect(jsonPath("$.data[0].documents[1].plannedVersions").isEmpty());
    }

    @Test
    @DisplayName("F-POL-03·15 탈퇴 정리와 동시에 조회하면 커밋 전까지 전체 이력이 보이고 커밋 뒤에는 본인 이력만 사라진다")
    void hidesWithdrawnHistoryAfterCommit() throws Exception {
        signup("a", "a-1");
        signup("b", "b-1");
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                    INSERT INTO withdrawal_cleanup(withdrawal_id,account_id,confirmed_at,status,retention_basis,expires_at)
                    VALUES ('w','a',now(),'SEPARATED','test',now()+interval '1 day')
                    """).update();
            var concurrent = CompletableFuture.supplyAsync(() -> history.execute("a"))
                    .orTimeout(10, TimeUnit.SECONDS)
                    .join();
            assertThat(concurrent).hasSize(1);
            assertThat(concurrent.getFirst().path("documents").size()).isEqualTo(2);
        });
        read("a").andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        read("b")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].signupRequestId").value("b-1"));
    }

    @Test
    @DisplayName("F-POL-03 E1 본인 문서의 종료 대조가 보류되면 확정되지 않은 버전을 노출하지 않는다")
    void failsOnUnresolvedClosure() throws Exception {
        signup("a", "a-1");
        jdbc.sql("UPDATE tenant_snapshot SET is_end_pending=true WHERE tenant_id='001'")
                .update();
        read("a")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_CONSENT_HISTORY_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-POL-03 E1 조회 장애는 빈 이력과 구별해 503으로 응답한다")
    void reportsUnavailableHistory() throws Exception {
        doThrow(new DataAccessResourceFailureException("offline")).when(jdbc).sql(contains("FROM consent_request"));
        read("a")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_CONSENT_HISTORY_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("동의 이력을 불러오지 못했습니다."));
    }
}
