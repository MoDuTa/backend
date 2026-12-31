package com.moduta.policy;

import static com.moduta.common.core.service.ServiceModule.INTEGRATION;
import static com.moduta.common.core.service.ServiceModule.TENANT;
import static com.moduta.common.core.testing.TestNumbers.next;
import static com.moduta.common.web.testing.TrustedRequests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.infra.client.TenantClient;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-17 이관 정책 검토·확정. API-POL-20의 기관별 자료를 실제 제약이 있는 DB에 넣는다. */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class ImportReviewIntegrationTest {
    private static final String GET = "/admin/policy/imports/latest";
    private static final String POST = "/admin/policy/import-confirmations";
    private static final String BASE = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String OTHER = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    TenantClient tenant;

    @BeforeEach
    void setup() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,applied_no,latest_no,is_import_open)
                VALUES ('001',7,8,true),('002',7,7,true)
                """).update();
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,effective_at,recorded_status,change_no)
                VALUES (?,'001','LOCAL','INITIAL','기본','최초',now()-interval '1 day','ACTIVE',1),
                       (?,'002','LOCAL','INITIAL','타 지역','최초',now()-interval '1 day','ACTIVE',1)
                """).param(BASE).param(OTHER).update();
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,charge_unit_minutes,unit_fee,grace_minutes,refund_days,refund_type)
                VALUES ('001',?,10,200,5,7,'NONE')
                """).param(BASE).update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
                VALUES ('001',?,'DAY','하루권','DAY',1000,60,1,'SELLING')
                """).param(BASE).update();
        jdbc.sql(
                        "INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action) VALUES('c1','001',?,1,'REGISTER')")
                .param(BASE)
                .update();
        receive(3);
        when(tenant.status("001")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return statusResponse("READY", 7, true);
        });
    }

    private void receive(int revision) {
        jdbc.sql("""
                INSERT INTO policy_import(tenant_id,source_revision,ready_applied_no,sources)
                VALUES ('001',?,7,'[
                  {"legacyOrgId":"A","sourceSystemId":"SYS","sourceRef":"A1","referenceText":null,
                   "rule":{"unitFee":200},"products":[],"issues":[{"issueKey":"A-HOURS","reason":"시간표 미제공"}]},
                  {"legacyOrgId":"B","sourceSystemId":"SYS","sourceRef":"B1","referenceText":"연중 운영",
                   "rule":{"monthlyOperatingHours":[]},"products":[],"issues":[]}]')
                """).param(revision).update();
    }

    private ApiResponse<TenantClient.Status> statusResponse(String state, long applied, boolean save) {
        boolean active = state.equals("ACTIVE");
        boolean managed = active || state.equals("READY");
        var flags = json.createObjectNode()
                .put("isSelectable", active)
                .put("isRentalAllowed", active)
                .put("isPurchaseAllowed", active)
                .put("isMapVisible", active)
                .put("isAccountManageAllowed", managed)
                .put("isAssetRegistrationAllowed", managed)
                .put("isPolicySaveAllowed", save);
        var now = Instant.now();
        return ApiResponse.of(
                new TenantClient.Status("001", state, flags, null, now, 8L, applied, now.minusSeconds(30), null));
    }

    private ObjectNode form() {
        return (ObjectNode) json.readTree("""
                {"sourceRevision":3,"baseVersionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632011","baseChangeNo":1,
                 "body":"10분당 300원, 12월 휴무","summary":"이관 확인",
                 "rule":{"chargeUnitMinutes":10,"unitFee":300,"graceMinutes":5,"feeCap":null,"theftHours":4,
                         "lossHours":24,"refundDays":7,"refundType":"PRORATED","monthlyOperatingHours":[{"month":12,"isClosed":true}]},
                 "products":[{"productCode":"DAY","productName":"하루권","productType":"DAY","price":1000,"rideMinutes":60,"validityDays":1,"saleStatus":"STOPPED"},
                            {"productCode":"WEEK","productName":"주간권","productType":"WEEK","price":5000,"rideMinutes":60,"validityDays":7,"saleStatus":"SELLING"}],
                 "reviews":[{"key":"REFUND","action":"ADJUST","reason":"일수 비례"},
                            {"key":"THEFT","action":"CONFIRM","reason":"4시간"},
                            {"key":"LOSS","action":"CONFIRM","reason":"24시간"},
                            {"key":"A-HOURS","action":"ADJUST","reason":"12월 휴무"}]}
                """);
    }

    private ResultActions compare(String path) throws Exception {
        return mvc.perform(get(path)
                .with(fromGateway().user(UserRole.TENANT_GENERAL, "reviewer").userTenant(new TenantId("001"))));
    }

    private ResultActions submit(String key, ObjectNode input) throws Exception {
        return mvc.perform(post(POST)
                .with(fromGateway().user(UserRole.TENANT_MASTER, "manager").userTenant(new TenantId("001")))
                .header("Idempotency-Key", key)
                .contentType("application/json")
                .content(json.writeValueAsBytes(input)));
    }

    private JsonNode success(String key, ObjectNode input) throws Exception {
        return json.readTree(submit(key, input)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private ResultActions readiness() throws Exception {
        return mvc.perform(get("/internal/policy/readiness-checks")
                        .param("tenantId", "001")
                        .with(fromService(TENANT)))
                .andExpect(status().isOk());
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private void unchanged() {
        assertThat(count("SELECT count(*) FROM policy_change")).isOne();
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        assertThat(count("SELECT count(*) FROM policy_import WHERE confirmed_version_id IS NOT NULL"))
                .isZero();
        assertThat(count("SELECT count(*) FROM current_document WHERE tenant_id='001' AND change_no=1"))
                .isOne();
    }

    @Test
    @DisplayName("F-POL-18·17 API-POL-20 정정본을 비교·확정한 뒤 재접수해도 API-POL-17의 확정 근거를 유지한다")
    void receivedCorrection() throws Exception {
        var draft = json.createObjectNode()
                .put("tenantId", "001")
                .put("readyAppliedNo", 7)
                .put("sourceRevision", 4);
        var sources = draft.putArray("sources");
        var complete = sources.addObject()
                .put("legacyOrgId", "B")
                .put("sourceSystemId", "SYS")
                .put("sourceRef", "B2")
                .put("referenceText", "10분당 300원, 12월 휴무");
        complete.set("rule", form().path("rule"));
        complete.set("products", form().path("products"));
        complete.putArray("issues");
        var missing = sources.addObject()
                .put("legacyOrgId", "A")
                .put("sourceSystemId", "SYS")
                .put("sourceRef", "A2")
                .putNull("referenceText");
        var partial = (ObjectNode) form().path("rule");
        partial.remove("monthlyOperatingHours");
        missing.set("rule", partial);
        missing.putArray("products");
        missing.putArray("issues").addObject().put("issueKey", "A-HOURS").put("reason", "시간표 미제공");
        submitDraft(draft);
        var result = compare(GET)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceRevision").value(4))
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"))
                .andExpect(
                        jsonPath("$.data.sources[0].rule.monthlyOperatingHours").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.sources[1].rule.monthlyOperatingHours[0].month")
                        .value(12))
                .andExpect(jsonPath("$.data.reviewKeys[3]").value("A-HOURS"))
                .andReturn();
        unchanged();
        var comparison =
                json.readTree(result.getResponse().getContentAsByteArray()).path("data");
        var request = form().put(
                        "sourceRevision", comparison.path("sourceRevision").asLong())
                .put("baseVersionId", comparison.path("baseVersionId").asString())
                .put("baseChangeNo", comparison.path("baseChangeNo").asLong());
        var confirmed = success("confirm-revision", request);
        submitDraft(draft);
        readiness()
                .andExpect(jsonPath("$.data.sourceRevision").value(4))
                .andExpect(jsonPath("$.data.importStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.confirmedVersionId")
                        .value(confirmed.path("versionId").asString()));
        verify(tenant).status("001");
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(2);
    }

    private void submitDraft(ObjectNode draft) throws Exception {
        mvc.perform(post("/internal/policy/imports")
                        .with(fromService(INTEGRATION, new TenantId("001")).idempotencyKey("draft-4"))
                        .header("X-Request-ID", next())
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(draft)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"));
    }

    @Test
    @DisplayName("API-POL-21 기본 최신 기관별 후보의 미제공과 연중 운영, 현재 구성과 확인 키를 구분한다")
    void latest() throws Exception {
        receive(4);
        compare(GET)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceRevision").value(4))
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(nullValue()))
                .andExpect(
                        jsonPath("$.data.sources[0].rule.monthlyOperatingHours").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.sources[0].issues[0].reason").value("시간표 미제공"))
                .andExpect(
                        jsonPath("$.data.sources[1].rule.monthlyOperatingHours").isEmpty())
                .andExpect(jsonPath("$.data.baseVersionId").value(BASE))
                .andExpect(jsonPath("$.data.baseChangeNo").value(1))
                .andExpect(jsonPath("$.data.current.body").value("기본"))
                .andExpect(jsonPath("$.data.current.rule.unitFee").value(200))
                .andExpect(jsonPath("$.data.current.products[0].productCode").value("DAY"))
                .andExpect(jsonPath("$.data.reviewKeys")
                        .value(org.hamcrest.Matchers.contains("REFUND", "THEFT", "LOSS", "A-HOURS")));
        verifyNoInteractions(tenant);
        unchanged();
    }

    @Test
    @DisplayName("API-POL-22 기본 즉시 시행과 근거·REGISTER·EV-POL-01·02만 저장하고 API-POL-17에 반영한다")
    void publish() throws Exception {
        var data = success("confirm", form());
        var id = data.path("versionId").asString();
        assertThat(id).isNotBlank().isNotEqualTo(BASE);
        assertThat(data.path("sourceRevision").asInt()).isEqualTo(3);
        assertThat(data.path("changeNo").asInt()).isEqualTo(2);
        assertThat(count("""
                SELECT count(*) FROM policy_import i JOIN document_version d ON i.confirmed_version_id=d.version_id
                JOIN policy_change c ON c.version_id=d.version_id
                WHERE i.tenant_id='001' AND i.source_revision=3 AND i.base_change_no=1 AND i.base_version_id=d.previous_version_id
                AND i.confirmed_by='manager' AND i.confirmed_at=d.effective_at AND jsonb_array_length(i.reviews)=4
                AND d.recorded_status='ACTIVE' AND d.reservation_id IS NULL AND c.action='REGISTER' AND c.change_no=2
                AND d.direct_changes->'directChangeMonths'='[12]'::jsonb
                AND d.direct_changes->'directChangeFields'='["unitFee","refundType"]'::jsonb
                """)).isOne();
        assertThat(count("SELECT count(*) FROM document_version WHERE tenant_id='001' AND recorded_status='PAST'"))
                .isOne();
        assertThat(count("SELECT count(*) FROM notice_dispatch")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM audit_receipt")).isOne();
        assertThat(
                        count(
                                "SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-02' AND payload->>'apiId'='API-POL-22'"))
                .isOne();
        assertThat(count("""
                SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-01' AND payload->>'changeAction'='REGISTER'
                AND payload->>'unitFee'='300' AND payload->'monthlyOperatingHours'->0->>'month'='12'
                AND jsonb_array_length(payload->'products')=2 AND NOT jsonb_exists_any(payload, ARRAY['sources','reviews','body'])
                """)).isOne();
        compare(GET)
                .andExpect(jsonPath("$.data.importStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.baseVersionId").value(id))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(id))
                .andExpect(jsonPath("$.data.current.products[0].saleStatus").value("STOPPED"));
        readiness()
                .andExpect(jsonPath("$.data.importStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(id))
                .andExpect(jsonPath("$.data.sellingProductCount").value(1));
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-POL-17 A1·A2 정정본 접수 뒤에도 같은 요청은 최초 결과만 반환하고 새 키로 이전 차수를 확정할 수 없다")
    void replay() throws Exception {
        var first = success("same", form());
        submit("new", form())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_IMPORT_CONFLICT"));
        receive(4);
        assertThat(success("same", form())).isEqualTo(first);
        submit("same", form().put("summary", "다른 내용"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_KEY_CONFLICT"));
        submit("old", form())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_IMPORT_CONFLICT"));
        readiness()
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.sourceRevision").value(4))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(nullValue()))
                .andExpect(jsonPath("$.data.currentVersionId")
                        .value(first.path("versionId").asString()));
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(2);
        verify(tenant).status("001");
    }

    @Test
    @DisplayName("F-POL-17 A1 두 요청이 동시에 같은 키를 보내도 확정 버전과 감사는 한 번만 남는다")
    void concurrentRetry() {
        var results = ConcurrentCalls.twice(() -> success("retry", form()));
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results.getFirst().value()).isEqualTo(results.getLast().value());
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-17 E3 서로 다른 키로 같은 차수를 동시에 확정하면 한 건만 성공한다")
    void concurrentConfirmations() {
        var results = ConcurrentCalls.together(
                () -> submit("a", form()).andReturn().getResponse().getStatus(),
                () -> submit("b", form()).andReturn().getResponse().getStatus());
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(count("SELECT count(*) FROM outbox_event")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-17 E1 관할 밖 조회와 본문 지자체·기준 버전은 거절하고 접근 거부만 감사한다")
    void scope() throws Exception {
        compare(GET + "?tenantId=002").andExpect(status().isForbidden());
        submit("body", form().put("tenantId", "002")).andExpect(status().isForbidden());
        submit("other", form().put("baseVersionId", OTHER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
        assertThat(
                        count(
                                "SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-02' AND payload->>'auditType'='ACCESS_DENIED'"))
                .isEqualTo(3);
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @ValueSource(strings = {"draft", "initial", "ready"})
    @DisplayName("API-POL-21 E1 미수신·기본 정책 없음·준비 상태 아님은 404")
    void notFound(String missing) throws Exception {
        String id = "initial".equals(missing) ? "003" : "001";
        switch (missing) {
            case "draft" -> jdbc.sql("DELETE FROM policy_import").update();
            case "initial" -> {
                jdbc.sql(
                                "INSERT INTO tenant_snapshot(tenant_id,applied_no,latest_no,is_import_open) VALUES ('003',7,7,true)")
                        .update();
                jdbc.sql("""
                        INSERT INTO policy_import(tenant_id,source_revision,ready_applied_no,sources)
                        SELECT '003',3,7,sources FROM policy_import WHERE tenant_id='001'
                        """).update();
            }
            default ->
                jdbc.sql("UPDATE tenant_snapshot SET is_import_open=false WHERE tenant_id='001'")
                        .update();
        }
        mvc.perform(get(GET).with(fromGateway()
                        .user(UserRole.TENANT_GENERAL, "reviewer")
                        .userTenant(new TenantId(id))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POL_IMPORT_NOT_FOUND"));
        if ("draft".equals(missing))
            submit("none", form())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POL_IMPORT_NOT_FOUND"));
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing",
                "duplicate",
                "extra",
                "mandatory",
                "issue",
                "reason",
                "hours",
                "month",
                "closed",
                "refund",
                "free",
                "fare",
                "cap",
                "loss",
                "price",
                "stop",
                "omit",
                "code",
                "duration",
                "zero",
                "many",
                "body",
                "summary"
            })
    @DisplayName("F-POL-17 E2 확인 키·조치·근거·시간표·요금·환불·상품이 미완성이면 409로 기존 시행본을 유지한다")
    void incomplete(String problem) throws Exception {
        var input = form();
        var reviews = (ArrayNode) input.path("reviews");
        var first = (ObjectNode) reviews.path(0);
        var rule = (ObjectNode) input.path("rule");
        var products = (ArrayNode) input.path("products");
        var day = (ObjectNode) products.path(0);
        var week = (ObjectNode) products.path(1);
        switch (problem) {
            case "missing" -> reviews.remove(3);
            case "duplicate" -> reviews.add(first.deepCopy());
            case "extra" -> first.put("key", "UNEXPECTED");
            case "mandatory" -> first.put("action", "EXCLUDE");
            case "issue" -> ((ObjectNode) reviews.path(3)).put("action", "CONFIRM");
            case "reason" -> first.put("reason", " ");
            case "hours" -> rule.remove("monthlyOperatingHours");
            case "month" ->
                rule.putArray("monthlyOperatingHours")
                        .addObject()
                        .put("month", 13)
                        .put("isClosed", true);
            case "closed" -> ((ObjectNode) rule.path("monthlyOperatingHours").path(0)).put("startTime", "09:00");
            case "refund" -> rule.putNull("refundDays").putNull("refundType");
            case "free" -> rule.remove("unitFee");
            case "fare" -> rule.put("unitFee", Integer.MAX_VALUE);
            case "cap" -> rule.put("feeCap", -1);
            case "loss" -> rule.put("lossHours", 73);
            case "price" -> week.put("price", -1);
            case "stop" -> day.put("price", 2000);
            case "omit" -> products.remove(0);
            case "code" -> week.put("productCode", "DAY");
            case "duration" -> week.put("validityDays", 0);
            case "zero" -> week.put("saleStatus", "STOPPED");
            case "many" -> {
                for (int i = 0; i < 20; i++) products.add(week.deepCopy().put("productCode", "P" + i));
            }
            default -> input.put(problem, " ");
        }
        submit("bad", input)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_IMPORT_INCOMPLETE"));
        verifyNoInteractions(tenant);
        unchanged();
    }

    @Test
    @DisplayName("F-POL-17 A2 일반 변경 이후 비교·준비 확인은 현재 버전과 확정 근거를 구분한다")
    void changedAfterImport() throws Exception {
        String confirmed = success("import", form()).path("versionId").asString();
        var request = json.createObjectNode()
                .put("action", "REGISTER")
                .put("baseVersionId", confirmed)
                .put("baseChangeNo", 2)
                .put("body", "10분당 400원, 12월 휴무")
                .put("summary", "요금 변경");
        request.putArray("directChangeItems").add("FARE");
        request.set("rule", ((ObjectNode) form().path("rule")).put("unitFee", 400));
        mvc.perform(post("/admin/policy/policy-changes")
                        .with(fromGateway()
                                .user(UserRole.TENANT_GENERAL, "editor")
                                .userTenant(new TenantId("001")))
                        .header("Idempotency-Key", "edit")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isImmediate").value(true));
        String current = jdbc.sql("SELECT version_id FROM current_document WHERE tenant_id='001'")
                .query(String.class)
                .single();
        assertThat(current).isNotEqualTo(confirmed);
        compare(GET)
                .andExpect(jsonPath("$.data.baseVersionId").value(current))
                .andExpect(jsonPath("$.data.current.rule.unitFee").value(400))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(confirmed));
        readiness()
                .andExpect(jsonPath("$.data.currentVersionId").value(current))
                .andExpect(jsonPath("$.data.confirmedVersionId").value(confirmed));
        receive(4);
        var next = form().put("sourceRevision", 4).put("baseVersionId", current).put("baseChangeNo", 3);
        var products = (ArrayNode) next.path("products");
        var week = (ObjectNode) products.path(1);
        for (int i = 0; i < 19; i++) products.add(week.deepCopy().put("productCode", "P" + i));
        var result = success("corrected", next);
        readiness()
                .andExpect(jsonPath("$.data.sourceRevision").value(4))
                .andExpect(jsonPath("$.data.sellingProductCount").value(20))
                .andExpect(jsonPath("$.data.confirmedVersionId")
                        .value(result.path("versionId").asString()));
    }

    @Test
    @DisplayName("R-POL-07 무료 0원과 연중 운영을 명시하고 사유를 남겨 제외하면 확정할 수 있다")
    void free() throws Exception {
        var input = form().put("body", "연중 24시간 무료");
        ((ObjectNode) input.path("rule")).put("unitFee", 0).putArray("monthlyOperatingHours");
        ((ObjectNode) input.path("reviews").path(3)).put("action", "EXCLUDE").put("reason", "자료가 없어 연중 운영으로 확정");
        success("free", input);
        compare(GET)
                .andExpect(jsonPath("$.data.current.rule.unitFee").value(0))
                .andExpect(jsonPath("$.data.current.rule.feeCap").value(nullValue()))
                .andExpect(jsonPath("$.data.current.rule.monthlyOperatingHours").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"revision", "order", "version", "closed"})
    @DisplayName("F-POL-17 E3·E4 Tenant 확인 중 먼저 반영된 정정본·변경 순서·시행 버전·상태를 잠금 후 구분한다")
    void changedDuringCheck(String change) throws Exception {
        when(tenant.status("001")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            switch (change) {
                case "revision" -> receive(4);
                case "order" ->
                    jdbc.sql(
                                    "INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action) VALUES('c2','001',?,2,'RECALCULATE')")
                            .param(BASE)
                            .update();
                case "closed" ->
                    jdbc.sql("UPDATE tenant_snapshot SET is_import_open=false WHERE tenant_id='001'")
                            .update();
                default -> {
                    jdbc.sql("UPDATE document_version SET recorded_status='PAST' WHERE tenant_id='001'")
                            .update();
                    jdbc.sql("""
                            INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,effective_at,recorded_status,change_no)
                            VALUES ('v2','001','LOCAL','GENERAL','다른 관리자','수정',now(),'ACTIVE',2)
                            """).update();
                    jdbc.sql("INSERT INTO operating_rule(tenant_id,version_id) VALUES ('001','v2')")
                            .update();
                    jdbc.sql(
                                    "INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action) VALUES ('c2','001','v2',2,'REGISTER')")
                            .update();
                }
            }
            return statusResponse("READY", 7, true);
        });
        String error = switch (change) {
            case "revision" -> "POL_IMPORT_CONFLICT";
            case "closed" -> "POL_TENANT_NOT_SAVABLE";
            default -> "POL_BASE_CHANGED";
        };
        submit("race", form())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(error));
        assertThat(count("SELECT count(*) FROM outbox_event")).isZero();
        assertThat(count("SELECT count(*) FROM policy_import WHERE confirmed_version_id IS NOT NULL"))
                .isZero();
        verify(tenant).status("001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "denied", "applied"})
    @DisplayName("F-POL-17 E4 준비·저장 허용·준비 적용 번호가 다르면 409")
    void notSavable(String problem) throws Exception {
        String state = switch (problem) {
            case "denied" -> "REGISTERED";
            case "active" -> "ACTIVE";
            default -> "READY";
        };
        when(tenant.status("001"))
                .thenReturn(statusResponse(state, "applied".equals(problem) ? 8 : 7, !"denied".equals(problem)));
        submit("denied", form())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_SAVABLE"));
        verify(tenant).status("001");
        unchanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"timeout", "missing", "contradiction", "save-contradiction", "missing-end"})
    @DisplayName("API-POL-22 E4 무응답·적용 번호 누락·모순은 503으로 보류하고 같은 키로 다시 시도한다")
    void unavailable(String problem) throws Exception {
        when(tenant.status("001"))
                .thenAnswer(invocation -> {
                    if ("timeout".equals(problem)) throw new IllegalStateException("timeout");
                    if ("save-contradiction".equals(problem)) return statusResponse("READY", 7, false);
                    if ("missing-end".equals(problem)) return statusResponse("ENDED", 7, false);
                    var response = statusResponse("READY", 7, true);
                    if ("missing".equals(problem))
                        return ApiResponse.of(new TenantClient.Status(
                                "001", "READY", response.data().flags()));
                    ((ObjectNode) response.data().flags()).put("isRentalAllowed", true);
                    return response;
                })
                .thenReturn(statusResponse("READY", 7, true));
        submit("again", form())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        unchanged();
        success("again", form());
        verify(tenant, times(2)).status("001");
    }
}
