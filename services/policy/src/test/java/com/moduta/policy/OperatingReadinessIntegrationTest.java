package com.moduta.policy;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.operatingquery.ReadOperatingReadiness;
import java.time.Instant;
import java.time.OffsetDateTime;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** F-POL-10 지자체 활성화·재개 준비 확인 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class OperatingReadinessIntegrationTest {
    private static final String URL = "/internal/policy/readiness-checks";
    private static final String FIRST = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String IMPORTED = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String NEXT = "0193d4e7-1da0-7fa4-a501-f4c7b1632013";

    @Autowired
    MockMvc mvc;

    @MockitoSpyBean
    JdbcClient jdbc;

    @Autowired
    ReadOperatingReadiness readiness;

    @Autowired
    PlatformTransactionManager transactions;

    private OffsetDateTime firstEffectiveAt;

    @BeforeEach
    void prepare() {
        firstEffectiveAt = jdbc.sql("SELECT now()-interval '1 day'")
                .query(OffsetDateTime.class)
                .single();
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,applied_no,latest_no,is_import_open)
                VALUES ('001',1,1,true),('002',1,1,true)
                """).update();
    }

    private ResultActions check(String id) throws Exception {
        return mvc.perform(get(URL).param("tenantId", id).with(fromService(TENANT)));
    }

    @Test
    @DisplayName("API-POL-17 내부 인증이 없거나 틀리면 401, 인증된 다른 서비스에는 403을 반환한다")
    void tenantOnly() throws Exception {
        mvc.perform(get(URL).param("tenantId", "001")).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).param("tenantId", "001")
                        .header("X-Internal-Service", "tenant")
                        .header("X-Internal-Token", "invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(URL).param("tenantId", "001").with(fromService(BILLING)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
    }

    @Test
    @DisplayName("API-POL-17 지자체 번호는 필수다")
    void requiredTenant() throws Exception {
        mvc.perform(get(URL).with(fromService(TENANT)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "000", "01", "01a", "1000", " 001", "００１"})
    @DisplayName("API-POL-17 지자체 번호는 001~999로 제한한다")
    void invalidTenant(String id) throws Exception {
        check(id)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
    }

    @Test
    @DisplayName("F-POL-10 E1 모르는 지자체는 404로 구분한다")
    void unknownTenant() throws Exception {
        check("999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_FOUND"));
    }

    @Test
    @DisplayName("F-POL-10 E1 정책이 없는 지자체도 조회 시각과 명시적인 null을 반환한다")
    void knownTenantWithoutPolicy() throws Exception {
        check("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.hasCurrentPolicy").value(false))
                .andExpect(jsonPath("$.data.currentVersionId").value(nullValue()))
                .andExpect(jsonPath("$.data.sellingProductCount").value(0))
                .andExpect(jsonPath("$.data.importStatus").value("MISSING"))
                .andExpect(jsonPath("$.data.sourceRevision").value(nullValue()))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(nullValue()))
                .andExpect(jsonPath("$.data.checkedAt").value(org.hamcrest.Matchers.endsWith("+09:00")));
        Instant.parse(readiness.execute("001").path("checkedAt").asString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 20, 21})
    @DisplayName("F-POL-10 E1 현재 버전의 판매 수를 범위 밖도 그대로 반환하고 타 지역·예약·판매 중지는 제외한다")
    void sellingCount(int count) throws Exception {
        publish(FIRST, 1, null, count, firstEffectiveAt);
        jdbc.sql("INSERT INTO reservation_scope(reservation_id,tenant_id) VALUES ('r1','001')")
                .update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    effective_at,recorded_status,change_no,reservation_id)
                VALUES (?,'001','LOCAL','GENERAL','예약','예정',now()+interval '1 day','PLANNED',2,'r1'),
                       (?,'002','LOCAL','INITIAL','타 지역','최초',?,'ACTIVE',1,null)
                """).params(IMPORTED, NEXT, firstEffectiveAt).update();
        products("001", IMPORTED, 2);
        products("002", NEXT, 3);
        check("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasCurrentPolicy").value(true))
                .andExpect(jsonPath("$.data.currentVersionId").value(FIRST))
                .andExpect(jsonPath("$.data.sellingProductCount").value(count));
    }

    @Test
    @DisplayName("F-POL-10 R-POL-03 시행 시각이 같으면 변경 순서가 큰 유효 버전을 사용한다")
    void sameEffectiveTime() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            publish(FIRST, 1, null, 1, firstEffectiveAt);
            publish(IMPORTED, 2, FIRST, 2, firstEffectiveAt);
            publish(NEXT, 3, IMPORTED, 3, firstEffectiveAt);
            jdbc.sql("""
                    UPDATE document_version SET cancelled_at=now(),cancel_reason='취소',recorded_status='CANCELLED'
                    WHERE tenant_id='001' AND version_id=?
                    """).param(NEXT).update();
        });
        check("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").value(IMPORTED))
                .andExpect(jsonPath("$.data.sellingProductCount").value(2));
    }

    @Test
    @DisplayName("F-POL-10 일반 변경 뒤에도 확정 근거는 남고 새 차수 검토 중에는 이전 확정을 반환하지 않는다")
    void latestRevision() throws Exception {
        publish(FIRST, 1, null, 1, firstEffectiveAt);
        receive(2);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var confirmedAt = firstEffectiveAt.plusHours(1);
            publish(IMPORTED, 2, FIRST, 2, confirmedAt);
            jdbc.sql("""
                    UPDATE policy_import SET base_version_id=?,base_change_no=1,confirmed_by='admin',
                        confirmed_at=?,confirmed_version_id=?,reviews='[
                            {"key":"REFUND","action":"CONFIRM","reason":"확인"},
                            {"key":"THEFT","action":"CONFIRM","reason":"확인"},
                            {"key":"LOSS","action":"CONFIRM","reason":"확인"}]'
                    WHERE tenant_id='001' AND source_revision=2
                    """).params(FIRST, confirmedAt, IMPORTED).update();
        });
        publish(NEXT, 3, IMPORTED, 3, firstEffectiveAt.plusHours(2));
        check("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").value(NEXT))
                .andExpect(jsonPath("$.data.sellingProductCount").value(3))
                .andExpect(jsonPath("$.data.importStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.sourceRevision").value(2))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(IMPORTED));
        receive(3);
        check("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").value(NEXT))
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.sourceRevision").value(3))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(nullValue()));
    }

    @Test
    @DisplayName("F-POL-10 E1 조회 장애를 미수신이나 정책 없음으로 응답하지 않는다")
    void unavailable() throws Exception {
        doThrow(new DataAccessResourceFailureException("offline"))
                .when(jdbc)
                .sql(contains("FROM latest_policy_import"));
        check("001")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_SNAPSHOT_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("F-POL-10 변경 커밋 전후의 정책과 판매 수, 최신 차수를 한 시점으로 읽는다")
    void concurrentChange() {
        publish(FIRST, 1, null, 1, firstEffectiveAt);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            publish(NEXT, 2, FIRST, 20, firstEffectiveAt.plusHours(1));
            receive(3);
            var before = CompletableFuture.supplyAsync(() -> readiness.execute("001"))
                    .orTimeout(10, TimeUnit.SECONDS)
                    .join();
            assertThat(before.path("currentVersionId").asString()).isEqualTo(FIRST);
            assertThat(before.path("sellingProductCount").asInt()).isEqualTo(1);
            assertThat(before.path("importStatus").asString()).isEqualTo("MISSING");
        });
        clearInvocations(jdbc);
        var after = readiness.execute("001");
        verify(jdbc, times(1)).sql(anyString());
        assertThat(after.path("currentVersionId").asString()).isEqualTo(NEXT);
        assertThat(after.path("sellingProductCount").asInt()).isEqualTo(20);
        assertThat(after.path("sourceRevision").asLong()).isEqualTo(3);
    }

    private void receive(long revision) {
        jdbc.sql("""
                INSERT INTO policy_import(tenant_id,source_revision,ready_applied_no,sources)
                VALUES ('001',?,1,'[{"legacyOrgId":"org","sourceSystemId":"old","sourceRef":"v1",
                    "referenceText":null,"rule":{},"products":[],"issues":[]}]')
                """).param(revision).update();
    }

    private void publish(String version, int order, String previous, int count, OffsetDateTime effectiveAt) {
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    effective_at,recorded_status,change_no,previous_version_id,registered_by)
                VALUES (?,'001','LOCAL',?,'정책','시행',?,'ACTIVE',?,?,'admin')
                """)
                .params(version, previous == null ? "INITIAL" : "GENERAL", effectiveAt, order, previous)
                .update();
        products("001", version, count);
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action,actor_id)
                VALUES (?,'001',?,?,'REGISTER','admin')
                """).params("change" + order, version, order).update();
    }

    private void products(String tenantId, String version, int count) {
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,charge_unit_minutes,unit_fee,grace_minutes,
                    refund_days,refund_type) VALUES (?,?,10,100,0,7,'NONE')
                """).params(tenantId, version).update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,
                    price,ride_minutes,validity_days,sale_status)
                SELECT ?,?,'DAY'||n,'일일권'||n,'DAY',1000,60,1,
                    CASE WHEN n=0 THEN 'STOPPED' ELSE 'SELLING' END FROM generate_series(0,?) n
                """).params(tenantId, version, count).update();
    }
}
