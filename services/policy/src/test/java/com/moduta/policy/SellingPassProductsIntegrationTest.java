package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.policy.infra.client.TenantClient;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-02 판매 중 이용권 확인 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class SellingPassProductsIntegrationTest {
    private static final String URL = "/policy/pass-products";
    private static final String KEY = "tenant:status:001";
    private static final String ACTIVE = """
            {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":3,"latestChangeNo":5,
             "flags":{"isSelectable":true,"isMapVisible":true,"isPurchaseAllowed":true,
                      "isRentalAllowed":true,"isPolicySaveAllowed":true,"isAccountManageAllowed":true,
                      "isAssetRegistrationAllowed":true}}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JsonMapper json;

    @MockitoBean
    TenantClient tenant;

    @BeforeEach
    void prepare() {
        redis.delete(KEY);
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id) VALUES ('001'),('002')")
                .update();
    }

    private ResultActions list() throws Exception {
        return mvc.perform(get(URL).param("tenantId", "001").with(fromGateway()));
    }

    private void products() {
        jdbc.sql("INSERT INTO reservation_scope(reservation_id,tenant_id) VALUES ('r1','001'),('r2','001')")
                .update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no,reservation_id)
                VALUES ('current','001','LOCAL','INITIAL','현재','최초',now()-interval '1 day','ACTIVE',1,null),
                       ('future','001','LOCAL','GENERAL','예약','변경',now()+interval '1 day','PLANNED',3,'r1'),
                       ('other','002','LOCAL','INITIAL','타 지역','최초',now(),'ACTIVE',1,null)
                """).update();
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,refund_days,refund_type)
                VALUES ('001','current',7,'NONE'),('001','future',14,'PRORATED'),('002','other',3,'NONE')
                """).update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,
                  price,ride_minutes,validity_days,sale_status) VALUES
                  ('001','current','DAY','일일권','DAY',1000,60,1,'SELLING'),
                  ('001','current','MONTH','월간권','MONTH',10000,60,30,'STOPPED'),
                  ('001','future','DAY','예약권','DAY',2000,90,1,'SELLING'),
                  ('002','other','DAY','다른 지역','DAY',500,30,1,'SELLING')
                """).update();
    }

    private String snapshot() {
        return jdbc.sql("""
                SELECT jsonb_build_array(
                    (SELECT jsonb_agg(d ORDER BY version_id) FROM document_version d),
                    (SELECT jsonb_agg(r ORDER BY version_id) FROM operating_rule r),
                    (SELECT jsonb_agg(p ORDER BY version_id,product_code) FROM pass_product p),
                    (SELECT jsonb_agg(s ORDER BY reservation_id) FROM reservation_scope s),
                    (SELECT jsonb_agg(t ORDER BY tenant_id) FROM tenant_snapshot t))::text
                """).query(String.class).single();
    }

    @Test
    @DisplayName("API-POL-03 F-POL-02 비로그인 조회는 해당 지역 현재 버전의 판매 상품과 환불 기준만 표시한다")
    void publicList() throws Exception {
        products();
        redis.opsForValue().set(KEY, ACTIVE);
        var before = snapshot();
        list().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"tenantId":"001","tenantStatus":"ACTIVE","isPurchasable":true,
                  "versionId":"current","refundDays":7,"refundType":"NONE",
                  "products":[{"productCode":"DAY","productName":"일일권","productType":"DAY",
                    "price":1000,"rideMinutes":60,"validityDays":1,"saleStatus":"SELLING"}]}}
                """, JsonCompareMode.STRICT));
        assertThat(snapshot()).isEqualTo(before);
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-02 시행 시각이 되면 PLANNED 기록 갱신 전에도 새 상품과 환불 기준을 함께 표시한다")
    void effectiveVersion() throws Exception {
        products();
        redis.opsForValue().set(KEY, ACTIVE);
        list().andExpect(jsonPath("$.data.versionId").value("current"));
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no,reservation_id)
                VALUES ('due','001','LOCAL','GENERAL','시행','변경',statement_timestamp(),'PLANNED',2,'r2')
                """).update();
        jdbc.sql(
                        "INSERT INTO operating_rule(tenant_id,version_id,refund_days,refund_type) VALUES ('001','due',0,'PRORATED')")
                .update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,
                  price,ride_minutes,validity_days,sale_status)
                VALUES ('001','due','MONTH','월간권','MONTH',9000,90,30,'SELLING')
                """).update();
        var before = snapshot();
        list().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("due"))
                .andExpect(jsonPath("$.data.refundDays").value(0))
                .andExpect(jsonPath("$.data.refundType").value("PRORATED"))
                .andExpect(jsonPath("$.data.products.length()").value(1))
                .andExpect(jsonPath("$.data.products[0].productCode").value("MONTH"))
                .andExpect(jsonPath("$.data.products[0].price").value(9000));
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("F-POL-02 A1 활성 지역에 현재 정책 또는 환불 기준이 없으면 null과 빈 상품 목록을 보낸다")
    void emptyList() throws Exception {
        redis.opsForValue().set(KEY, ACTIVE);
        list().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"tenantId":"001","tenantStatus":"ACTIVE","isPurchasable":true,
                  "versionId":null,"refundDays":null,"refundType":null,"products":[]}}
                """, JsonCompareMode.STRICT));
        initialPolicy();
        list().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"tenantId":"001","tenantStatus":"ACTIVE","isPurchasable":true,
                  "versionId":"initial","refundDays":null,"refundType":null,"products":[]}}
                """, JsonCompareMode.STRICT));
    }

    private void initialPolicy() {
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no)
                VALUES ('initial','001','LOCAL','INITIAL','기본','최초',now()-interval '1 day','ACTIVE',1)
                """).update();
        jdbc.sql("INSERT INTO operating_rule(tenant_id,version_id) VALUES ('001','initial')")
                .update();
    }

    @Test
    @DisplayName("API-POL-03 F-POL-02 E1 등록 대기는 기본 정책 번호와 null인 환불 기준을 주고 구매를 차단한다")
    void registered() throws Exception {
        initialPolicy();
        assertBeforeActivation("REGISTERED", "initial", """
                {"data":{"tenantId":"001","tenantStatus":"REGISTERED","isPurchasable":false,
                  "versionId":"initial","refundDays":null,"refundType":null,"products":[]}}
                """);
    }

    @Test
    @DisplayName("API-POL-03 F-POL-02 E1 준비는 현재 버전과 환불 기준을 유지하고 판매 중인 상품도 숨긴다")
    void ready() throws Exception {
        products();
        assertBeforeActivation("READY", "current", """
                {"data":{"tenantId":"001","tenantStatus":"READY","isPurchasable":false,
                  "versionId":"current","refundDays":7,"refundType":"NONE","products":[]}}
                """);
    }

    private void assertBeforeActivation(String state, String versionId, String expected) throws Exception {
        var source = TenantStatusFixture.current(json, "001", state);
        var cached = json.createObjectNode()
                .put("tenantId", source.tenantId())
                .put("operationStatus", source.operationStatus())
                .put("appliedNo", source.appliedNo())
                .put("latestChangeNo", source.latestChangeNo())
                .putNull("firstActivatedAt")
                .putNull("endedAt")
                .putNull("cleanupCompletedAt");
        cached.set("flags", source.flags());
        redis.opsForValue().set(KEY, cached.toString());
        var before = snapshot();
        list().andExpect(status().isOk()).andExpect(content().json(expected, JsonCompareMode.STRICT));
        assertDocumentsHidden(versionId);
        verifyNoInteractions(tenant);

        redis.delete(KEY);
        when(tenant.status("001")).thenReturn(ApiResponse.of(source));
        list().andExpect(status().isOk()).andExpect(content().json(expected, JsonCompareMode.STRICT));
        verify(tenant).status("001");
        assertThat(snapshot()).isEqualTo(before);
        assertDocumentsHidden(versionId);
        verify(tenant, times(3)).status("001");
    }

    // API-POL-01·02 F-POL-01 E1. 판매 목록에서 받은 버전 번호로도 원문을 읽을 수 없다.
    private void assertDocumentsHidden(String versionId) throws Exception {
        for (var request : List.of(
                get("/policy/documents").param("documentType", "LOCAL").param("tenantId", "001"),
                get("/policy/documents/{versionId}", versionId))) {
            mvc.perform(request.with(fromGateway()))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POL_DOCUMENT_NOT_PUBLIC"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    @DisplayName("F-POL-02 E1 캐시가 없고 원본이 중지 상태면 구매를 차단하고 현재 환불 기준을 유지한다")
    void blocked() throws Exception {
        products();
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "PAUSED")));
        var before = snapshot();
        list().andExpect(status().isOk()).andExpect(content().json("""
                {"data":{"tenantId":"001","tenantStatus":"PAUSED","isPurchasable":false,
                  "versionId":"current","refundDays":7,"refundType":"NONE","products":[]}}
                """, JsonCompareMode.STRICT));
        verify(tenant).status("001");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("F-POL-02 E1 종료 상태 캐시는 원본 재조회나 미시행 예약 취소 없이 빈 목록으로 답한다")
    void ended() throws Exception {
        products();
        var end = delayedClosure();
        var cached = json.createObjectNode()
                .put("tenantId", "001")
                .put("operationStatus", "ENDED")
                .put("latestChangeNo", 6)
                .put("appliedNo", 6)
                .put("endedAt", end.toString());
        cached.set("flags", endFlags());
        redis.opsForValue().set(KEY, cached.toString());
        var before = snapshot();
        list().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantStatus").value("ENDED"))
                .andExpect(jsonPath("$.data.versionId").value("current"))
                .andExpect(jsonPath("$.data.refundDays").value(7))
                .andExpect(jsonPath("$.data.isPurchasable").value(false))
                .andExpect(jsonPath("$.data.products").isEmpty());
        verifyNoInteractions(tenant);
        assertThat(snapshot()).isEqualTo(before);
    }

    private JsonNode endFlags() {
        return json.readTree(ACTIVE.replace("true", "false")).path("flags");
    }

    private OffsetDateTime delayedClosure() {
        return jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                  effective_at,recorded_status,change_no,reservation_id)
                VALUES ('late','001','LOCAL','GENERAL','종료 후','예약',now()-interval '1 hour','PLANNED',2,'r2')
                RETURNING effective_at
                """).query(OffsetDateTime.class).single();
    }

    @Test
    @DisplayName("F-POL-02 E1 종료 통지가 지연되면 원본의 실제 종료 시각 이후 예약을 제외하고 취소하지 않는다")
    void endedAtSource() throws Exception {
        products();
        var end = delayedClosure().minusMinutes(1).toInstant();
        var source = new TenantClient.Status("001", "ENDED", endFlags(), null, end.plusSeconds(1), 6L, 6L, end, end);
        when(tenant.status("001")).thenReturn(ApiResponse.of(source));
        var before = snapshot();
        list().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("current"))
                .andExpect(jsonPath("$.data.refundType").value("NONE"))
                .andExpect(jsonPath("$.data.products").isEmpty());
        verify(tenant).status("001");
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?tenantId=", "?tenantId=000", "?tenantId=01", "?tenantId=0001", "?tenantId=00a"})
    @DisplayName("API-POL-03 지자체 번호가 누락되거나 001~999가 아니면 400으로 거절한다")
    void invalid(String query) throws Exception {
        mvc.perform(get(URL + query).with(fromGateway()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-02 E1 Tenant가 없는 번호로 확인한 경우만 404로 답한다")
    void unknownTenant() throws Exception {
        when(tenant.status("001")).thenThrow(RemoteCallException.error("tenant", 404, "TNT_TENANT_NOT_FOUND"));
        list().andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("POL_TENANT_NOT_FOUND"));
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("R-POL-05 캐시 판정 모순과 읽기 장애 때마다 원본을 한 번 확인한다")
    void fallback() throws Exception {
        products();
        when(tenant.status("001")).thenReturn(ApiResponse.of(TenantStatusFixture.current(json, "001", "ACTIVE")));
        redis.opsForValue().set(KEY, ACTIVE.replace("\"isPurchaseAllowed\":true", "\"isPurchaseAllowed\":false"));
        list().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.products[0].productCode").value("DAY"));
        verify(tenant).status("001");
        redis.delete(KEY);
        redis.opsForList().leftPush(KEY, "wrong type");
        list().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isPurchasable").value(true));
        verify(tenant, times(2)).status("001");
    }

    @Test
    @DisplayName("F-POL-02 E2 원본의 지역·판정값 불일치, 변경 정보·종료 시각 누락은 503으로 답한다")
    void invalidSource() throws Exception {
        var active = TenantStatusFixture.current(json, "001", "ACTIVE");
        var flags = json.readTree(ACTIVE.replace("true", "false")).path("flags");
        var invalid = List.of(
                TenantStatusFixture.current(json, "002", "ACTIVE"),
                new TenantClient.Status("001", "ACTIVE", flags, null, null, 3L, 3L, active.appliedAt(), null),
                new TenantClient.Status("001", "ACTIVE", active.flags()),
                new TenantClient.Status("001", "ENDED", flags, null, null, 4L, 4L, active.appliedAt(), null));
        for (var source : invalid) {
            when(tenant.status("001")).thenReturn(ApiResponse.of(source));
            unavailable();
        }
        verify(tenant, times(invalid.size())).status("001");
    }

    @Test
    @DisplayName("F-POL-02 E2 원본 무응답·호출 거절·장애는 503이고 상품을 공개하지 않는다")
    void unavailableSource() throws Exception {
        products();
        when(tenant.status("001"))
                .thenThrow(RemoteCallException.noResponse("tenant", new java.net.SocketTimeoutException()))
                .thenThrow(RemoteCallException.error("tenant", 403, "TNT_CALLER_DENIED"))
                .thenThrow(RemoteCallException.error("tenant", 503, "TNT_SOURCE_UNAVAILABLE"));
        unavailable();
        unavailable();
        unavailable();
        verify(tenant, times(3)).status("001");
    }

    private void unavailable() throws Exception {
        list().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
