package com.moduta.policy;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.policy.application.operatingquery.ReadOperatingSnapshot;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-01·06·14 월별 운영시간의 원문, 관리자 조회와 사본 복구 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class OperatingQueryIntegrationTest {
    @Autowired
    MockMvc mvc;

    @MockitoSpyBean
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReadOperatingSnapshot snapshot;

    @Autowired
    PlatformTransactionManager transactions;

    @MockitoBean
    TenantClient tenant;

    @MockitoBean
    TenantStatusCache cache;

    private static final TenantId SEOUL = new TenantId("001");
    private static final TenantId DAEJEON = new TenantId("002");
    private static final String CURRENT = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String FUTURE = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String CANCELLED = "0193d4e7-1da0-7fa4-a501-f4c7b1632013";
    private static final String OTHER = "0193d4e7-1da0-7fa4-a501-f4c7b1632014";
    private static final String TERMS = "0193d4e7-1da0-7fa4-a501-f4c7b1632015";
    private static final String MISSING = "0193d4e7-1da0-7fa4-a501-f4c7b1632016";
    private static final String PUBLIC = "/policy/documents/{id}";
    private static final String ADMIN = "/admin/policy/policy-versions";
    private static final String SNAPSHOT = "/internal/policy/tenants/{id}/policy-snapshot";
    private static final String ORDERS = "/internal/policy/change-orders";

    private TrustedRequests reader() {
        return fromGateway().user(UserRole.TENANT_GENERAL, "reader").userTenant(SEOUL);
    }

    @BeforeEach
    void prepare() {
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id) VALUES ('001'),('002')")
                .update();
        jdbc.sql("INSERT INTO reservation_scope(reservation_id,tenant_id) VALUES ('r1','001'),('r2','001')")
                .update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no,reservation_id,direct_changes)
                VALUES (?,'001','LOCAL','INITIAL','서울','최초',now()-interval '1 day','ACTIVE',1,null,null),
                  (?,'001','LOCAL','GENERAL','여름','7월 변경',now()+interval '14 days','PLANNED',2,'r1',
                    '{"directChangeItems":["MONTHLY_OPERATING_HOURS"],"directChangeMonths":[7]}'),
                  (?,'001','LOCAL','GENERAL','종전','취소 예정',now()+interval '20 days','PLANNED',3,'r2',null)
                """).params(CURRENT, FUTURE, CANCELLED).update();
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,monthly_operating_hours,refund_days,refund_type)
                VALUES ('001',?,'[{"month":1,"startTime":"07:00","endTime":"20:00"}]',7,'NONE'),
                  ('001',?,'[{"month":1,"startTime":"07:00","endTime":"20:00"},
                                    {"month":7,"startTime":"06:00","endTime":"23:00"}]',7,'NONE')
                """).params(CURRENT, FUTURE).update();
        jdbc.sql("INSERT INTO operating_rule(tenant_id,version_id) VALUES ('001',?)")
                .param(CANCELLED)
                .update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,
                  price,ride_minutes,validity_days,sale_status) VALUES
                  ('001',?,'DAY','일일권','DAY',1000,60,1,'SELLING'),
                  ('001',?,'MONTH','월간권','MONTH',10000,60,30,'STOPPED')
                """).params(CURRENT, CURRENT).update();
        jdbc.sql("""
                UPDATE document_version SET cancelled_at=now(),cancel_reason='철회',recorded_status='CANCELLED'
                WHERE version_id=?
                """).param(CANCELLED).update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                VALUES ('c1','001',?,1,'REGISTER'),('c2','001',?,2,'REGISTER'),
                       ('c3','001',?,3,'REGISTER'),('c4','001',?,4,'CANCEL')
                """).params(CURRENT, FUTURE, CANCELLED, CANCELLED).update();
    }

    private void addOtherPolicy() {
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no)
                VALUES (?,'002','LOCAL','INITIAL','타 지역','최초',now(),'ACTIVE',1)
                """).param(OTHER).update();
        jdbc.sql("INSERT INTO operating_rule(tenant_id,version_id) VALUES ('002',?)")
                .param(OTHER)
                .update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                VALUES ('c5','002',?,1,'REGISTER')
                """).param(OTHER).update();
    }

    @Test
    @DisplayName("API-POL-02·11 공개 시간표와 관리자 시간표가 일치하고 판매 중지 상품은 관리자만 본다")
    void publicAndAdminHours() throws Exception {
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "ACTIVE")));
        var publicData = mvc.perform(get(PUBLIC, CURRENT).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.rule.monthlyOperatingHours[0].month").value(1))
                .andExpect(jsonPath("$.data.rule.monthlyOperatingHours[0].startTime")
                        .value("07:00"))
                .andExpect(
                        jsonPath("$.data.rule.monthlyOperatingHours[0].endTime").value("20:00"))
                .andExpect(jsonPath("$.data.products.length()").value(1))
                .andExpect(jsonPath("$.data.products[0].productCode").value("DAY"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var adminData = mvc.perform(get(ADMIN + "/{id}", CURRENT).with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.products.length()").value(2))
                .andExpect(jsonPath("$.data.directChangeMonths").isEmpty())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(json.readTree(adminData).at("/data/rule"))
                .isEqualTo(json.readTree(publicData).at("/data/rule"));
        mvc.perform(get(ADMIN + "/{id}", FUTURE).with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.directChangeMonths[0]").value(7))
                .andExpect(jsonPath("$.data.directChangeItems[0]").value("MONTHLY_OPERATING_HOURS"))
                .andExpect(
                        jsonPath("$.data.rule.monthlyOperatingHours.length()").value(2))
                .andExpect(jsonPath("$.data.lastChangeNo").value(4));
    }

    private void setSeoulHours(String versionId, String schedule) {
        assertThat(jdbc.sql("""
                UPDATE operating_rule SET monthly_operating_hours=CAST(? AS jsonb)
                WHERE tenant_id='001' AND version_id=?
                """).params(schedule, versionId).update()).isOne();
    }

    @Test
    @DisplayName("API-POL-02·11·19 월 휴무와 운영시간이 공개·관리자 상세와 현재·예정 사본에서 동일하다")
    void sameClosureAcrossViews() throws Exception {
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "ACTIVE")));
        String current = """
                [{"month":1,"isClosed":true}]""";
        String planned = """
                [{"month":1,"isClosed":true},{"month":7,"startTime":"06:00","endTime":"23:00"}]""";
        setSeoulHours(CURRENT, current);
        setSeoulHours(FUTURE, planned);
        var recovered = json.readTree(mvc.perform(get(SNAPSHOT, "001").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion.versionId").value(CURRENT))
                .andExpect(jsonPath("$.data.plannedVersions.length()").value(1))
                .andExpect(jsonPath("$.data.plannedVersions[0].versionId").value(FUTURE))
                .andReturn()
                .getResponse()
                .getContentAsByteArray());
        for (String version : new String[] {CURRENT, FUTURE}) {
            var visible = mvc.perform(get(PUBLIC, version).with(fromGateway()))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            var admin = mvc.perform(get(ADMIN + "/{id}", version).with(reader()))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            var path = version.equals(CURRENT) ? "/data/currentVersion" : "/data/plannedVersions/0";
            assertThat(recovered.at(path + "/monthlyOperatingHours"))
                    .isEqualTo(json.readTree(version.equals(CURRENT) ? current : planned))
                    .isEqualTo(json.readTree(visible).at("/data/rule/monthlyOperatingHours"))
                    .isEqualTo(json.readTree(admin).at("/data/rule/monthlyOperatingHours"));
        }
    }

    @Test
    @DisplayName("API-POL-02·19 취소된 예약의 휴무는 공개 원문과 복구 사본에서 제외한다")
    void cancelledClosureIsNotPublished() throws Exception {
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "ACTIVE")));
        setSeoulHours(CANCELLED, """
                [{"month":12,"isClosed":true}]""");
        mvc.perform(get(PUBLIC, CANCELLED).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.rule").value(nullValue()))
                .andExpect(jsonPath("$..isClosed").isEmpty());
        mvc.perform(get(SNAPSHOT, "001").with(fromService(BILLING)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersion.versionId").value(CURRENT))
                .andExpect(jsonPath("$.data.plannedVersions.length()").value(1))
                .andExpect(jsonPath("$.data.plannedVersions[0].versionId").value(FUTURE))
                .andExpect(jsonPath("$..isClosed").isEmpty());
    }

    @Test
    @DisplayName("API-POL-02·11·19 다른 지자체의 월 휴무가 내 시간표에 섞이지 않고 관할 밖 상세·사본을 거절한다")
    void closureStaysWithItsTenant() throws Exception {
        addOtherPolicy();
        setSeoulHours(CURRENT, """
                [{"month":1,"isClosed":true}]""");
        when(tenant.status("002")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "002", "ACTIVE")));
        var otherReader =
                fromGateway().user(UserRole.TENANT_GENERAL, "other-reader").userTenant(DAEJEON);
        mvc.perform(get(PUBLIC, OTHER).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rule.monthlyOperatingHours").isEmpty());
        mvc.perform(get(ADMIN + "/{id}", OTHER).with(otherReader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rule.monthlyOperatingHours").isEmpty());
        mvc.perform(get(SNAPSHOT, "002").with(fromService(RENTAL_REGIONAL, DAEJEON)))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.currentVersion.monthlyOperatingHours").isEmpty())
                .andExpect(jsonPath("$.data.plannedVersions").isEmpty());
        mvc.perform(get(ADMIN + "/{id}", CURRENT).with(otherReader))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(get(SNAPSHOT, "001").with(fromService(RENTAL_REGIONAL, DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("F-POL-01 A1 취소된 원문에 월별 운영시간을 노출하지 않는다")
    void hidesCancelledHours() throws Exception {
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "PAUSED")));
        mvc.perform(get(PUBLIC, CANCELLED).with(fromGateway()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.rule").value(nullValue()))
                .andExpect(jsonPath("$.data.currentVersionId").value(CURRENT));
    }

    @Test
    @DisplayName("API-POL-02 없는 버전은 지자체 조회 없이 404를 반환한다")
    void missingPublicVersion() throws Exception {
        mvc.perform(get(PUBLIC, MISSING).with(fromGateway()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_VERSION_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verifyNoInteractions(tenant, cache);
    }

    @ParameterizedTest
    @ValueSource(strings = {"REGISTERED", "READY"})
    @DisplayName("API-POL-02 F-POL-01 E1 등록 대기·준비 지자체의 원문과 시간표를 숨긴다")
    void hidesNotYetPublicHours(String state) throws Exception {
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", state)));
        mvc.perform(get(PUBLIC, CURRENT).with(fromGateway()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_DOCUMENT_NOT_PUBLIC"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("API-POL-02 F-POL-01 E2 지자체 상태 확인 실패 시 시간표를 공개하지 않는다")
    void refusesUnverifiedPublicHours() throws Exception {
        when(tenant.status("001")).thenThrow(RemoteCallException.noResponse("tenant", null));
        mvc.perform(get(PUBLIC, CURRENT).with(fromGateway()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-POL-06 E1 관할 밖 버전은 없는 버전과 같은 404로 숨기고 접근 거절만 감사한다")
    void rejectsOtherTenant() throws Exception {
        addOtherPolicy();
        for (String id : new String[] {OTHER, MISSING}) {
            mvc.perform(get(ADMIN + "/" + id).with(reader()))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POL_VERSION_NOT_FOUND"));
        }
        assertThat(jdbc.sql("""
                 SELECT tenant_id FROM outbox_event WHERE event_type='EV-POL-02'
                   AND payload->>'apiId'='API-POL-11' AND payload->>'deniedReason'='OUT_OF_SCOPE'
                 """).query(String.class).list()).containsExactly("002");
        mvc.perform(get(ADMIN).param("tenantId", "002").with(reader()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
    }

    @Test
    @DisplayName("API-POL-11 F-POL-06 E1 플랫폼 약관 조회를 404로 거절하고 관할 없는 약관 접근으로 감사한다")
    void auditsTermsOutsideAdminScope() throws Exception {
        jdbc.sql("""
                INSERT INTO document_version(version_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no)
                VALUES (?,'TERMS','INITIAL','약관 원문','최초',now(),'ACTIVE',1)
                """).param(TERMS).update();
        mvc.perform(get(ADMIN + "/{id}", TERMS).with(reader()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_VERSION_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
        var audit = json.readTree(jdbc.sql("""
                SELECT payload::text FROM outbox_event
                WHERE event_type='EV-POL-02' AND tenant_id IS NULL AND payload->>'tenantId' IS NULL
                  AND payload->>'auditType'='ACCESS_DENIED' AND payload->>'apiId'='API-POL-11'
                """).query(String.class).single());
        assertThat(audit.path("documentType").asString()).isEqualTo("TERMS");
        assertThat(audit.path("versionId").asString()).isEqualTo(TERMS);
        assertThat(audit.path("actorTenantId").asString()).isEqualTo("001");
        assertThat(audit.path("deniedReason").asString()).isEqualTo("OUT_OF_SCOPE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-version", "0193d4e7-1da0-4fa4-a501-f4c7b1632011"})
    @DisplayName("API-POL-11 UUIDv7이 아닌 버전 번호는 관할 조회 전에 거절한다")
    void rejectsMalformedVersion(String versionId) throws Exception {
        mvc.perform(get(ADMIN + "/{id}", versionId).with(reader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-02'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("API-POL-10 F-POL-06 E2 지원하지 않는 버전 상태는 거절한다")
    void rejectsUnknownStatus() throws Exception {
        mvc.perform(get(ADMIN).param("status", "CURRENT").with(reader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
    }

    @Test
    @DisplayName("API-POL-10·F-POL-06 E2 시행 시각 내림차순으로 이동하고 조건이 바뀐 커서와 잘못된 크기를 거절한다")
    void scopesCursor() throws Exception {
        addOtherPolicy();
        var page = mvc.perform(get(ADMIN).param("size", "1").with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].versionId").value(CANCELLED))
                .andExpect(jsonPath("$.data[0].changeNo").value(4))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        var cursor = json.readTree(page).at("/page/nextCursor").asString();
        mvc.perform(get(ADMIN).param("cursor", cursor).with(reader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].versionId").value(FUTURE))
                .andExpect(jsonPath("$.data[1].versionId").value(CURRENT));
        mvc.perform(get(ADMIN).param("cursor", cursor).param("status", "ACTIVE").with(reader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        mvc.perform(get(ADMIN).param("size", "101").with(reader())).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("F-POL-14 대조와 복구에 현재·미시행 버전의 전체 시간표와 취소까지 반영한 순서를 돌려준다")
    void snapshotIncludesWholeRule() throws Exception {
        addOtherPolicy();
        mvc.perform(get(ORDERS).with(fromService(BILLING)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].lastChangeNo").value(4));
        mvc.perform(get(ORDERS).param("tenantId", "001").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get(SNAPSHOT, "001").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastChangeNo").value(4))
                .andExpect(jsonPath("$.data.currentVersion.monthlyOperatingHours[0].startTime")
                        .value("07:00"))
                .andExpect(jsonPath("$.data.currentVersion.products.length()").value(2))
                .andExpect(jsonPath("$.data.plannedVersions.length()").value(1))
                .andExpect(jsonPath("$.data.plannedVersions[0].monthlyOperatingHours[1].month")
                        .value(7));
        mvc.perform(get(SNAPSHOT, "002").with(fromService(BILLING)))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.currentVersion.monthlyOperatingHours").isEmpty())
                .andExpect(jsonPath("$.data.plannedVersions").isEmpty());
        verifyNoInteractions(tenant, cache);
    }

    @Test
    @DisplayName("API-POL-18·19 지역 누락이나 다른 지역 요청, 허용하지 않은 호출자를 거절한다")
    void rejectsScopeMismatch() throws Exception {
        addOtherPolicy();
        mvc.perform(get(ORDERS).with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_TENANT_MISMATCH"));
        mvc.perform(get(SNAPSHOT, "002").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_TENANT_MISMATCH"));
        mvc.perform(get(SNAPSHOT, "001").with(fromService(ACCOUNT))).andExpect(status().isForbidden());
        mvc.perform(get(SNAPSHOT, "003").with(fromService(BILLING)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("API-POL-18 F-POL-14 E1 지역에 정책 이력이 없으면 다른 지역 순서나 빈 목록을 반환하지 않는다")
    void noChangeHistoryForRegion() throws Exception {
        mvc.perform(get(ORDERS).param("tenantId", DAEJEON.value()).with(fromService(RENTAL_REGIONAL, DAEJEON)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("API-POL-18 F-POL-14 E1 변경 원장 조회에 실패하면 일부 순서를 보내지 않고 503을 반환한다")
    void unavailableChangeHistory() throws Exception {
        doThrow(new DataAccessResourceFailureException("offline")).when(jdbc).sql(contains("FROM policy_change"));
        mvc.perform(get(ORDERS).with(fromService(BILLING)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_SNAPSHOT_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("F-POL-14 E1 이력이 있어도 현재 버전이 없으면 예정 시간표와 null을 구분한다")
    void separatesEmptyCurrentFromMissingHistory() throws Exception {
        jdbc.sql("""
                UPDATE document_version SET recorded_status='CANCELLED',cancelled_at=now(),cancel_reason='철회'
                WHERE tenant_id='001' AND version_id=?
                """).param(CURRENT).update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                VALUES ('c6','001',?,5,'CANCEL')
                """).param(CURRENT).update();
        mvc.perform(get(SNAPSHOT, "001").with(fromService(BILLING)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastChangeNo").value(5))
                .andExpect(jsonPath("$.data.currentVersion").value(nullValue()))
                .andExpect(jsonPath("$.data.plannedVersions[0].versionId").value(FUTURE));
    }

    @Test
    @DisplayName("F-POL-14 E1 예약에 운영 규칙이 없으면 일부만 담은 사본을 돌려주지 않는다")
    void rejectsPartialSource() throws Exception {
        jdbc.sql("DELETE FROM operating_rule WHERE tenant_id='001' AND version_id=?")
                .param(FUTURE)
                .update();
        mvc.perform(get(SNAPSHOT, "001").with(fromService(BILLING)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_SNAPSHOT_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-POL-14 E2 동시 재계산의 변경 순서와 월별 운영시간을 같은 시점으로 읽는다")
    void concurrentRecalculation() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.sql("""
                    UPDATE operating_rule SET monthly_operating_hours='[]'::jsonb
                    WHERE tenant_id='001' AND version_id=?
                    """).param(FUTURE).update();
            jdbc.sql("""
                    INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                    VALUES ('new','001',?,5,'RECALCULATE')
                    """).param(FUTURE).update();
            var before = CompletableFuture.supplyAsync(() -> snapshot.execute("001"))
                    .orTimeout(10, TimeUnit.SECONDS)
                    .join();
            assertThat(before.path("lastChangeNo").asLong()).isEqualTo(4);
            assertThat(before.at("/plannedVersions/0/monthlyOperatingHours").size())
                    .isEqualTo(2);
        });
        var after = snapshot.execute("001");
        assertThat(after.path("lastChangeNo").asLong()).isEqualTo(5);
        assertThat(after.at("/plannedVersions/0/changeNo").asLong()).isEqualTo(5);
        assertThat(after.at("/plannedVersions/0/monthlyOperatingHours").isEmpty())
                .isTrue();
    }
}
