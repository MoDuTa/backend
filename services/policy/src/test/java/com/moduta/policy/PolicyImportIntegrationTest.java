package com.moduta.policy;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.policy.infra.client.TenantClient;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-18 기존 정책 초안 접수 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
class PolicyImportIntegrationTest {
    private static final String URL = "/internal/policy/imports";
    private static final String FIRST = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String CONFIRMED = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String SOURCE = """
            {"legacyOrgId":"ORG1","sourceSystemId":"SYS1","sourceRef":"REF1",
             "referenceText":"기본 60분, 12월 신규 대여 휴무",
             "rule":{"chargeUnitMinutes":10,"unitFee":200,"graceMinutes":5,"feeCap":null,
                     "theftHours":4,"lossHours":24,"monthlyOperatingHours":[{"month":12,"isClosed":true}],
                     "refundDays":7,"refundType":"PRORATED"},
             "products":[{"productCode":"DAY","productName":"일일권","productType":"DAY","price":1000,
                          "rideMinutes":60,"validityDays":1,"saleStatus":"SELLING"}],
             "issues":[]}
            """;
    private static final String MISSING = """
            {"legacyOrgId":"ORG2","sourceSystemId":"SYS1","sourceRef":"REF2",
             "referenceText":null,"rule":{},"products":[],
             "issues":[{"issueKey":"TIME","reason":"시간표 미제공"},{"issueKey":"FARE","reason":"요금 미제공"}]}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PlatformTransactionManager transactions;

    @MockitoBean
    TenantClient tenant;

    private OffsetDateTime firstEffectiveAt;

    @BeforeEach
    void prepare() {
        firstEffectiveAt = jdbc.sql("SELECT now()-interval '1 day'")
                .query(OffsetDateTime.class)
                .single();
        jdbc.sql("""
                INSERT INTO tenant_snapshot(tenant_id,applied_no,latest_no,is_import_open)
                VALUES ('001',2,5,true),('002',2,2,true)
                """).update();
    }

    @AfterEach
    void localOnly() {
        verifyNoInteractions(tenant);
    }

    private ObjectNode body(long revision, String... sources) {
        var body = json.createObjectNode()
                .put("tenantId", "001")
                .put("sourceRevision", revision)
                .put("readyAppliedNo", 2);
        var rows = body.putArray("sources");
        for (String source : sources) rows.add(json.readTree(source));
        return body;
    }

    private ResultActions submit(String key, ObjectNode request) throws Exception {
        return submit(fromService(INTEGRATION, SEOUL).idempotencyKey(key), request);
    }

    private ResultActions submit(TrustedRequests headers, ObjectNode request) throws Exception {
        return mvc.perform(post(URL)
                .with(headers)
                .header("X-Request-ID", next())
                .contentType("application/json")
                .content(request.toString()));
    }

    private void accepted(String key, ObjectNode request) throws Exception {
        submit(key, request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceRevision")
                        .value(request.path("sourceRevision").asLong()))
                .andExpect(jsonPath("$.data.importStatus").value("PENDING"));
    }

    private void rejected(String key, ObjectNode request, int status, String code) throws Exception {
        submit(key, request)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("API-POL-20 E1 지역 Integration 인증 실패와 인증 후 관할 불일치를 구분한다")
    void authentication() throws Exception {
        var request = body(3, SOURCE);
        mvc.perform(post(URL)).andExpect(status().isUnauthorized());
        submit(fromService(INTEGRATION, SEOUL).tenant(DAEJEON).idempotencyKey("a"), request)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("POL_INTERNAL_AUTH_REQUIRED"));
        submit(fromService(RENTAL_REGIONAL, SEOUL).idempotencyKey("b"), request)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POL_FORBIDDEN"));
        rejected("c", request.put("tenantId", "002"), 403, "POL_TENANT_MISMATCH");
        assertThat(count("policy_import")).isZero();
        assertThat(count("idempotency_key")).isZero();
    }

    @Test
    @DisplayName("API-POL-20 E1 추적 번호와 1~80자 멱등 키가 필요하다")
    void headers() throws Exception {
        var request = body(3, SOURCE);
        submit(fromService(INTEGRATION, SEOUL), request).andExpect(status().isBadRequest());
        rejected("x".repeat(81), request, 400, "POL_INVALID_INPUT");
        mvc.perform(post(URL)
                        .with(fromService(INTEGRATION, SEOUL).idempotencyKey("key"))
                        .contentType("application/json")
                        .content(request.toString()))
                .andExpect(status().isBadRequest());
        accepted("x".repeat(80), request);
    }

    @Test
    @DisplayName("F-POL-18 기본 흐름 전체 초안만 보관하고 기존 정책·판매·배포·공지·동의는 유지한다")
    void draftOnly() throws Exception {
        publish(FIRST, 1, null, firstEffectiveAt);
        var day = SOURCE.replace("ORG1", "ORG3")
                .replace("[{\"month\":12,\"isClosed\":true}]", "[]")
                .replace("\"issues\":[]", "\"issues\":[{\"issueKey\":\"DEC\",\"reason\":\"12월 휴무 상이\"}]");
        accepted("a", body(3, MISSING, day, SOURCE));
        var saved = json.readTree(jdbc.sql(
                        "SELECT sources::text FROM policy_import WHERE tenant_id='001' AND source_revision=3 AND ready_applied_no=2")
                .query(String.class)
                .single());
        assertThat(saved.path(0)).isEqualTo(json.readTree(SOURCE));
        assertThat(saved.path(1).path("rule").has("monthlyOperatingHours")).isFalse();
        assertThat(saved.path(1).path("issues").path(0).path("issueKey").asString())
                .isEqualTo("FARE");
        assertThat(saved.path(2).path("rule").path("monthlyOperatingHours")).isEqualTo(json.createArrayNode());
        readiness(3, "PENDING", FIRST);
        assertThat(count("document_version")).isOne();
        assertThat(count("policy_change")).isOne();
        assertThat(count("pass_product")).isOne();
        assertThat(jdbc.sql("SELECT price FROM pass_product WHERE tenant_id='001'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(500);
        for (String table : new String[] {"notice_dispatch", "outbox_event", "consent_request", "consent_choice"})
            assertThat(count(table)).as(table).isZero();
    }

    @Test
    @DisplayName("F-POL-18 E1 누락 기관·중복 조합·금지 자료와 잘못된 확인 사항은 저장하지 않는다")
    void invalidInputs() throws Exception {
        rejected("empty", body(3), 400, "POL_INVALID_INPUT");
        rejected("duplicate", body(3, SOURCE, SOURCE), 400, "POL_INVALID_INPUT");
        rejected("issue", body(3, MISSING, MISSING.replace("ORG2", "ORG3")), 400, "POL_INVALID_INPUT");
        rejected("member", body(3, SOURCE).put("memberId", "x"), 400, "POL_INVALID_INPUT");
        rejected("number", body(3, SOURCE).put("readyAppliedNo", 1.5), 400, "POL_INVALID_INPUT");
        rejected("max", body(9007199254740992L, SOURCE), 400, "POL_INVALID_INPUT");
        rejected("min", body(0, SOURCE), 400, "POL_INVALID_INPUT");
        rejected("tenant", body(3, SOURCE).put("tenantId", "000"), 400, "POL_INVALID_INPUT");
        for (String key : new String[] {"REFUND", "THEFT", "LOSS", " ", "FARE"})
            rejected(next(), body(3, MISSING.replace("TIME", key)), 400, "POL_INVALID_INPUT");
        rejected("reason", body(3, MISSING.replace("시간표 미제공", " ")), 400, "POL_INVALID_INPUT");
        rejected(
                "payment",
                body(3, MISSING.replace("\"rule\":{}", "\"rule\":{\"paymentId\":1}")),
                400,
                "POL_INVALID_INPUT");
        rejected(
                "consent",
                body(3, MISSING.replace("\"reason\"", "\"consent\":true,\"reason\"")),
                400,
                "POL_INVALID_INPUT");
        assertThat(count("policy_import")).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "phone", "name", "payment", "product", "hours", "reason", "price", "fee", "loss", "ref", "text",
                "blank", "extra"
            })
    @DisplayName("API-POL-20 E1 후보의 허용 항목·자료형·범위와 시간표 미제공 사유를 검사한다")
    void invalidSource(String field) throws Exception {
        var request = body(3, SOURCE);
        var source = (ObjectNode) request.at("/sources/0");
        var rule = (ObjectNode) source.path("rule");
        var product = (ObjectNode) source.at("/products/0");
        switch (field) {
            case "phone" -> source.put("phoneNumber", "x");
            case "name" -> rule.put("memberName", "x");
            case "payment" -> product.put("paymentHistory", "x");
            case "product" -> product.put("productType", "day");
            case "hours" -> ((ObjectNode) rule.at("/monthlyOperatingHours/0")).put("isClosed", false);
            case "reason" -> rule.remove("monthlyOperatingHours");
            case "price" -> product.put("price", -1);
            case "fee" -> rule.put("unitFee", "0");
            case "loss" -> rule.put("lossHours", 73);
            case "ref" -> source.put("sourceRef", "x".repeat(41));
            case "text" -> source.remove("referenceText");
            case "blank" -> source.put("referenceText", " ");
            case "extra" -> rule.put("monthlyOperatingHours", false);
            default -> throw new AssertionError(field);
        }
        rejected("bad", request, 400, "POL_INVALID_INPUT");
        assertThat(count("policy_import")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"false,1000", "false,2000", "true,1000", "true,2000"})
    @DisplayName("API-POL-20 F-POL-18 E1 한 기관·시스템의 상품 코드 중복은 가격과 확인 사항에 관계없이 거절한다")
    void duplicateProductCode(boolean withIssue, int price) throws Exception {
        var request = body(3, SOURCE);
        var products = (ArrayNode) request.at("/sources/0/products");
        var duplicate = ((ObjectNode) products.path(0)).deepCopy().put("price", price);
        products.add(duplicate);
        if (withIssue) {
            var issues = (ArrayNode) request.at("/sources/0/issues");
            issues.addObject().put("issueKey", "DAY_DUP").put("reason", "일일권 코드 중복");
        }

        rejected("duplicate", request, 400, "POL_INVALID_INPUT");
        products.add(products.remove(0));
        rejected("duplicate", request, 400, "POL_INVALID_INPUT");
        assertThat(count("policy_import")).isZero();
        assertThat(count("idempotency_key")).isZero();
    }

    @Test
    @DisplayName("API-POL-20 F-POL-18 서로 다른 시스템의 같은 코드와 상품 순서만 바뀐 재전송은 허용한다")
    void distinctProductCodesReplay() throws Exception {
        var request = body(3, SOURCE, SOURCE.replace("SYS1", "SYS2"));
        var products = (ArrayNode) request.at("/sources/0/products");
        products.add(((ObjectNode) products.path(0))
                .deepCopy()
                .put("productCode", "DAY_PLUS")
                .put("price", 2000));
        accepted("first", request);
        products.add(products.remove(0));
        accepted("first", request);
        accepted("retry", request);
        assertThat(count("policy_import")).isOne();
    }

    @Test
    @DisplayName("F-POL-18 E1 기관 간 운영 조건과 동일 코드 상품 충돌은 확인 사항을 함께 받아야 한다")
    void conflictsNeedReview() throws Exception {
        var second = SOURCE.replace("ORG1", "ORG2");
        var differentPrice = second.replace("1000", "2000");
        rejected("rule", body(3, SOURCE, second.replace("200,", "300,")), 400, "POL_INVALID_INPUT");
        rejected("price", body(3, SOURCE, differentPrice), 400, "POL_INVALID_INPUT");
        assertThat(count("policy_import")).isZero();
        accepted("same", body(3, SOURCE, second));
        accepted(
                "review",
                body(
                        4,
                        SOURCE,
                        differentPrice.replace(
                                "\"issues\":[]",
                                "\"issues\":[{\"issueKey\":\"DAY_PRICE\",\"reason\":\"일일권 가격 상이\"}]")));
    }

    @Test
    @DisplayName("F-POL-18 기관과 확인 항목의 순서가 바뀌어도 같은 결과이며 다른 지역의 키와 차수는 독립이다")
    void normalized() throws Exception {
        var request = body(3, MISSING, SOURCE);
        accepted("a", request);
        var reordered = body(3, SOURCE, MISSING);
        var issues = (ArrayNode) reordered.at("/sources/1/issues");
        issues.add(issues.remove(0));
        var source = (ObjectNode) reordered.at("/sources/0");
        source.set("legacyOrgId", source.remove("legacyOrgId"));
        accepted("a", reordered);
        accepted("b", reordered);
        submit(
                        fromService(INTEGRATION, DAEJEON).idempotencyKey("a"),
                        body(3, SOURCE).put("tenantId", "002"))
                .andExpect(status().isOk());
        assertThat(count("policy_import")).isEqualTo(2);
    }

    @Test
    @DisplayName("API-POL-20 0원 상한과 무제한, 시간표 생략과 연중 운영은 다른 내용이다")
    void distinctValues() throws Exception {
        var request = body(3, SOURCE, MISSING);
        accepted("a", request);
        var zero = request.deepCopy();
        ((ObjectNode) zero.at("/sources/0/rule")).put("feeCap", 0);
        rejected("a", zero, 409, "POL_KEY_CONFLICT");
        rejected("b", zero, 409, "POL_IMPORT_CONFLICT");
        ((ObjectNode) request.at("/sources/1/rule")).putArray("monthlyOperatingHours");
        rejected("a", request, 409, "POL_KEY_CONFLICT");
        rejected("c", request, 409, "POL_IMPORT_CONFLICT");
    }

    @Test
    @DisplayName("F-POL-18 E2 키·차수 충돌과 미접수 하위 차수를 구분하고 전체 정정본만 검토 대상으로 삼는다")
    void corrections() throws Exception {
        var first = body(3, SOURCE, MISSING);
        accepted("a", first);
        var correction = body(5, SOURCE.replace("REF1", "REF3"), MISSING);
        rejected("a", correction, 409, "POL_KEY_CONFLICT");
        rejected("b", body(3, SOURCE.replace("REF1", "REF3"), MISSING), 409, "POL_IMPORT_CONFLICT");
        rejected("c", body(5, SOURCE), 400, "POL_INVALID_INPUT");
        rejected("d", body(5, SOURCE, MISSING.replace("SYS1", "SYS2")), 400, "POL_INVALID_INPUT");
        accepted("e", correction);
        rejected("f", body(4, SOURCE, MISSING), 409, "POL_IMPORT_CONFLICT");
        accepted("old", first);
        assertThat(count("policy_import")).isEqualTo(2);
        assertThat(jdbc.sql("SELECT source_revision FROM latest_policy_import WHERE tenant_id='001'")
                        .query(Long.class)
                        .single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-POL-18 E3 사본 누락·종료 확인 보류·적용 번호 불일치 뒤 같은 키로 재시도한다")
    void retry() throws Exception {
        var request = body(3, SOURCE);
        jdbc.sql("DELETE FROM tenant_snapshot WHERE tenant_id='001'").update();
        rejected("a", request, 503, "POL_TENANT_STATUS_UNAVAILABLE");
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id) VALUES ('001')").update();
        rejected("a", request, 503, "POL_TENANT_STATUS_UNAVAILABLE");
        jdbc.sql("UPDATE tenant_snapshot SET applied_no=1,is_end_pending=true WHERE tenant_id='001'")
                .update();
        rejected("a", request, 503, "POL_TENANT_STATUS_UNAVAILABLE");
        jdbc.sql("UPDATE tenant_snapshot SET is_end_pending=false,is_import_open=true WHERE tenant_id='001'")
                .update();
        rejected("a", request, 409, "POL_TENANT_NOT_SAVABLE");
        rejected("a", body(4, SOURCE), 409, "POL_KEY_CONFLICT");
        jdbc.sql("UPDATE tenant_snapshot SET applied_no=2,is_import_open=false WHERE tenant_id='001'")
                .update();
        rejected("a", request, 409, "POL_TENANT_NOT_SAVABLE");
        assertThat(count("policy_import")).isZero();
        jdbc.sql("UPDATE tenant_snapshot SET is_import_open=true WHERE tenant_id='001'")
                .update();
        accepted("a", request);
        jdbc.sql("UPDATE tenant_snapshot SET is_import_open=false,ended_at=now() WHERE tenant_id='001'")
                .update();
        rejected("b", body(4, SOURCE), 409, "POL_TENANT_NOT_SAVABLE");
        accepted("a", request);
        assertThat(count("policy_import")).isOne();
    }

    @Test
    @DisplayName("F-POL-18 확정 뒤 재전송에는 최초 PENDING을 반환하고 새 차수가 와도 확정 근거와 시행본은 남긴다")
    void replayAfterConfirmation() throws Exception {
        publish(FIRST, 1, null, firstEffectiveAt);
        var request = body(3, SOURCE);
        accepted("a", request);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var confirmedAt = firstEffectiveAt.plusHours(1);
            publish(CONFIRMED, 2, FIRST, confirmedAt);
            jdbc.sql("""
                    UPDATE policy_import SET base_version_id=?,base_change_no=1,confirmed_by='admin',
                        confirmed_at=?,confirmed_version_id=?,reviews='[
                            {"key":"REFUND","action":"CONFIRM","reason":"확인"},
                            {"key":"THEFT","action":"CONFIRM","reason":"확인"},
                            {"key":"LOSS","action":"CONFIRM","reason":"확인"}]'
                    WHERE tenant_id='001' AND source_revision=3
                    """).params(FIRST, confirmedAt, CONFIRMED).update();
        });
        accepted("a", request);
        accepted("b", request);
        readiness(3, "CONFIRMED", CONFIRMED);
        accepted("c", body(4, SOURCE));
        readiness(4, "PENDING", CONFIRMED);
        assertThat(jdbc.sql(
                                "SELECT confirmed_version_id FROM policy_import WHERE tenant_id='001' AND source_revision=3")
                        .query(String.class)
                        .single())
                .isEqualTo(CONFIRMED);
    }

    @Test
    @DisplayName("F-POL-18 동시 재시도는 한 번만 저장하고 서로 다른 키로 같은 차수를 다르게 보내면 하나만 접수한다")
    void concurrent() {
        var retries = ConcurrentCalls.twice(
                () -> submit("same", body(3, SOURCE)).andReturn().getResponse().getStatus());
        assertThat(retries).allSatisfy(r -> {
            assertThat(r.error()).isNull();
            assertThat(r.value()).isEqualTo(200);
        });
        var results = ConcurrentCalls.together(
                () -> submit("a", body(4, SOURCE)).andReturn().getResponse().getStatus(),
                () -> submit("b", body(4, SOURCE.replace("REF1", "REF2")))
                        .andReturn()
                        .getResponse()
                        .getStatus());
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(count("policy_import")).isEqualTo(2);
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private void readiness(int revision, String state, String current) throws Exception {
        mvc.perform(get("/internal/policy/readiness-checks")
                        .param("tenantId", "001")
                        .with(fromService(TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentVersionId").value(current))
                .andExpect(jsonPath("$.data.sellingProductCount").value(1))
                .andExpect(jsonPath("$.data.sourceRevision").value(revision))
                .andExpect(jsonPath("$.data.importStatus").value(state));
    }

    private void publish(String version, int order, String previous, OffsetDateTime effectiveAt) {
        jdbc.sql("""
                INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,
                    effective_at,recorded_status,change_no,previous_version_id,registered_by)
                VALUES (?,'001','LOCAL',?,'정책','시행',?,'ACTIVE',?,?,'admin')
                """)
                .params(version, previous == null ? "INITIAL" : "GENERAL", effectiveAt, order, previous)
                .update();
        jdbc.sql("""
                INSERT INTO operating_rule(tenant_id,version_id,charge_unit_minutes,unit_fee,grace_minutes,refund_days,refund_type)
                VALUES ('001',?,10,100,0,7,'NONE')
                """).param(version).update();
        jdbc.sql("""
                INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
                VALUES ('001',?,'DAY','하루권','DAY',500,60,1,'SELLING')
                """).param(version).update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action,actor_id)
                VALUES (?,'001',?,?,'REGISTER','admin')
                """).params("change" + order, version, order).update();
    }
}
