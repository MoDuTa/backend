package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.notice.RetryNotices;
import com.moduta.policy.application.operating.CreateInitialPolicy;
import com.moduta.policy.application.operatingquery.ReadOperatingReadiness;
import com.moduta.policy.application.operatingquery.ReadOperatingSnapshot;
import com.moduta.policy.infra.client.TenantClient;
import java.time.*;
import java.time.temporal.ChronoUnit;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-08 이용권 상품 일괄 변경 */
@IntegrationTest
@AutoConfigureMockMvc
@SpringBootTest(properties = {"moduta.policy.notice.general-days=5", "moduta.policy.notice.adverse-days=20"})
class ProductChangeIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReadOperatingSnapshot snapshot;

    @Autowired
    ReadOperatingReadiness readiness;

    @Autowired
    CreateInitialPolicy initial;

    @Autowired
    RetryNotices retry;

    @MockitoBean
    TenantClient tenant;

    @MockitoBean
    DatabaseTime db;

    private static final String REVIEW = "/admin/policy/product-change-reviews";
    private static final String SAVE = "/admin/policy/product-changes";
    private static final String BASE = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.ofHours(9))
            .truncatedTo(ChronoUnit.SECONDS)
            .minusMinutes(1);

    @BeforeEach
    void setUp() {
        when(db.now()).thenReturn(now.toInstant());
        statusOf("ACTIVE", true);
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id,tenant_name,info_change_no) VALUES ('001','가람시',1)")
                .update();
        jdbc.sql("""
            INSERT INTO document_version(version_id,tenant_id,document_type,change_kind,body,summary,effective_at,recorded_status,change_no)
            VALUES ('0193d4e7-1da0-7fa4-a501-f4c7b1632011','001','LOCAL','INITIAL','기본','최초',now()-interval '2 days','ACTIVE',1)
            """).update();
        jdbc.sql("""
            INSERT INTO operating_rule(tenant_id,version_id,charge_unit_minutes,unit_fee,grace_minutes,refund_days,refund_type)
            VALUES ('001','0193d4e7-1da0-7fa4-a501-f4c7b1632011',5,200,5,7,'NONE')
            """).update();
        jdbc.sql("""
            INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
            VALUES ('001','0193d4e7-1da0-7fa4-a501-f4c7b1632011','DAY','하루권','DAY',1000,60,1,'SELLING')
            """).update();
        jdbc.sql(
                        "INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action) VALUES('c1','001','0193d4e7-1da0-7fa4-a501-f4c7b1632011',1,'REGISTER')")
                .update();
    }

    private ObjectNode flags(String status, Boolean save) {
        boolean active = status.equals("ACTIVE"),
                operating = active || status.equals("PAUSED"),
                managed = operating || status.equals("READY");
        return json.createObjectNode()
                .put("isSelectable", active)
                .put("isPurchaseAllowed", active)
                .put("isRentalAllowed", active)
                .put("isMapVisible", operating)
                .put("isAccountManageAllowed", managed)
                .put("isAssetRegistrationAllowed", managed)
                .put("isPolicySaveAllowed", save);
    }

    private void statusOf(String status, Boolean flag) {
        when(tenant.status("001")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return ApiResponse.of(new TenantClient.Status("001", status, flags(status, flag)));
        });
    }

    private ObjectNode day(int price) {
        return json.createObjectNode()
                .put("productCode", "DAY")
                .put("productName", "하루권")
                .put("productType", "DAY")
                .put("price", price)
                .put("rideMinutes", 60)
                .put("validityDays", 1)
                .put("saleStatus", "SELLING");
    }

    private ObjectNode week() {
        return day(4000).put("productCode", "WEEK").put("productName", "주간권").put("validityDays", 7);
    }

    private ObjectNode form(int last, ObjectNode... products) {
        var request = json.createObjectNode()
                .put("action", "REGISTER")
                .put("baseVersionId", BASE)
                .put("baseChangeNo", last);
        var rows = request.putArray("products");
        for (var row : products) rows.add(row);
        return request;
    }

    private ObjectNode planned(int last, int days, ObjectNode... products) {
        return form(last, products)
                .put("effectiveAt", now.plusDays(days).toString())
                .put("changeKind", "GENERAL")
                .put("body", "상품 변경 원문")
                .put("summary", "이용권 변경");
    }

    private ObjectNode cancellation(int last, String id) {
        return json.createObjectNode()
                .put("baseVersionId", BASE)
                .put("baseChangeNo", last)
                .put("action", "CANCEL")
                .put("targetReservationId", id);
    }

    private ResultActions submit(String path, String key, ObjectNode request) throws Exception {
        var call = post(path)
                .with(fromGateway().user(UserRole.TENANT_GENERAL, "operator").userTenant(new TenantId("001")))
                .contentType("application/json")
                .content(json.writeValueAsBytes(request));
        if (!key.isEmpty()) call.header("Idempotency-Key", key);
        return mvc.perform(call);
    }

    private JsonNode ok(String path, String key, ObjectNode request) throws Exception {
        return json.readTree(submit(path, key, request)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private JsonNode save(String key, ObjectNode request) throws Exception {
        return ok(SAVE, key, request);
    }

    private JsonNode reject(ObjectNode request, String conflict, String code) throws Exception {
        var before = snapshot.execute("001");
        int count = count("outbox_event");
        var notices = jdbc.sql("SELECT * FROM notice_dispatch ORDER BY change_no")
                .query()
                .listOfRows();
        var preview = submit(REVIEW, "", request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isSavable").value(false))
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value(conflict))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        submit(SAVE, java.util.UUID.randomUUID().toString(), request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(code));
        var after = snapshot.execute("001");
        // 조회할 때마다 새로 부여하는 시각과 저장된 정책 상태를 따로 검증한다.
        assertThat(OffsetDateTime.parse(after.path("readAt").asString()))
                .isAfterOrEqualTo(OffsetDateTime.parse(before.path("readAt").asString()));
        assertThat(after.path("currentVersion")).isEqualTo(before.path("currentVersion"));
        assertThat(after.path("plannedVersions")).isEqualTo(before.path("plannedVersions"));
        assertThat(after.path("lastChangeNo")).isEqualTo(before.path("lastChangeNo"));
        assertThat(count("outbox_event")).isEqualTo(count);
        assertThat(jdbc.sql("SELECT * FROM notice_dispatch ORDER BY change_no")
                        .query()
                        .listOfRows())
                .isEqualTo(notices);
        return json.readTree(preview).path("data");
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private java.util.List<String> events(String type, String key) {
        return jdbc.sql(
                        "SELECT payload->>? FROM outbox_event WHERE event_type=? ORDER BY (payload->>'changeNo')::bigint")
                .param(key)
                .param("EV-POL-" + type)
                .query(String.class)
                .list();
    }

    @Test
    @DisplayName("F-POL-08 기본 READY 최초 상품은 검토 후 즉시 시행하고 원문·요금·환불·휴무를 보존한다")
    void firstProduct() throws Exception {
        statusOf("READY", true);
        jdbc.sql("DELETE FROM pass_product WHERE tenant_id='001'").update();
        jdbc.sql("""
          UPDATE operating_rule SET monthly_operating_hours='[{"month":6,"isClosed":true}]' WHERE tenant_id='001'
          """).update();
        var request = form(1, day(1000));
        var review = ok(REVIEW, "", request);
        assertThat(review.path("isImmediate").asBoolean()).isTrue();
        assertThat(review.path("isSavable").asBoolean()).isTrue();
        assertThat(review.at("/results/0/previousVersionId").asString()).isEqualTo(BASE);
        assertThat(review.at("/results/0/versionId").isNull()).isTrue();
        assertThat(count("pass_product")).isZero();
        assertThat(count("outbox_event")).isZero();
        var saved = save("first", request);
        assertThat(saved.at("/results/0/status").asString()).isEqualTo("ACTIVE");
        assertThat(saved.at("/results/0/changedItems")).isEqualTo(json.readTree("[\"PRODUCTS\"]"));
        assertThat(saved.at("/results/0/body").asString()).isEqualTo("기본");
        assertThat(saved.at("/results/0/rule/refundDays").asInt()).isEqualTo(7);
        var current = snapshot.execute("001").path("currentVersion");
        assertThat(current.at("/monthlyOperatingHours/0/isClosed").asBoolean()).isTrue();
        assertThat(current.path("unitFee").asInt()).isEqualTo(200);
        assertThat(current.path("products")).isEqualTo(request.path("products"));
        assertThat(save("first", request)).isEqualTo(saved);
        submit(SAVE, "first", form(1, day(1300)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_KEY_CONFLICT"));
        verify(tenant, times(2)).status("001");
        assertThat(count("outbox_event")).isEqualTo(2);
        assertThat(events("01", "changeAction")).containsExactly("REGISTER");
        assertThat(events("02", "apiId")).containsExactly("API-POL-15");
    }

    @Test
    @DisplayName("F-POL-08 기본 ACTIVE 상품 추가와 기존 상품 판매 중지는 즉시 시행하고 원래 버전을 남긴다")
    void stopAndAdd() throws Exception {
        var result = save("stop", form(1, week(), day(1000).put("saleStatus", "STOPPED")));
        assertThat(result.path("isImmediate").asBoolean()).isTrue();
        assertThat(result.at("/results/0/products/0/saleStatus").asString()).isEqualTo("STOPPED");
        assertThat(count("pass_product")).isEqualTo(3);
        assertThat(json.readTree(events("01", "products").getFirst())).isEqualTo(result.at("/results/0/products"));
        assertThat(events("04", "noticeAction")).isEmpty();
        assertThat(jdbc.sql("SELECT sale_status FROM pass_product WHERE tenant_id='001' AND version_id=?")
                        .param(BASE)
                        .query(String.class)
                        .single())
                .isEqualTo("SELLING");
    }

    @Test
    @DisplayName("F-POL-08 상품 변경 공지 회신 누락 시 상품을 다시 저장하거나 정책 사본을 재발행하지 않는다")
    void retryProductNotice() throws Exception {
        save("new", planned(1, 10, day(1200), week()));
        int products = count("pass_product");
        NoticeOutbox.markSent(jdbc);
        when(db.now()).thenReturn(now.plusMinutes(1).toInstant());
        assertThat(retry.execute()).isOne();
        assertThat(events("04", "changeNo")).containsExactly("2", "2");
        assertThat(events("01", "changeNo")).containsExactly("2");
        assertThat(events("02", "apiId")).containsExactly("API-POL-15");
        assertThat(count("pass_product")).isEqualTo(products);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "PAUSED"})
    @DisplayName("F-POL-08 A1 가격 변경과 상품 추가는 전체 예약하며 교체·취소·재시도에 필요한 건만 알린다")
    void lifecycle(String state) throws Exception {
        statusOf(state, true);
        var first = planned(1, 10, day(1200), week());
        assertThat(ok(REVIEW, "", first).path("isImmediate").asBoolean()).isFalse();
        var created = save("new", first);
        String id = created.at("/results/0/reservationId").asString();
        assertThat(created.at("/results/0/status").asString()).isEqualTo("PLANNED");
        assertThat(snapshot.execute("001")
                        .at("/currentVersion/products/0/price")
                        .asInt())
                .isEqualTo(1000);
        var patch = planned(2, 12, day(1100), week()).put("action", "REPLACE").put("targetReservationId", id);
        var replaced = save("replace", patch);
        assertThat(replaced.at("/results/0/changeNo").asLong()).isEqualTo(4);
        assertThat(save("replace", patch)).isEqualTo(replaced);
        var cancel = cancellation(4, id);
        var removed = save("cancel", cancel);
        assertThat(removed.at("/results/0/outcome").asString()).isEqualTo("CANCELLED");
        assertThat(save("cancel", cancel)).isEqualTo(removed);
        assertThat(events("01", "changeNo")).containsExactly("2", "4");
        assertThat(events("03", "changeAction")).containsExactly("REPLACE", "CANCEL");
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH", "REPLACE", "REMOVE");
        assertThat(events("02", "apiId")).containsExactly("API-POL-15", "API-POL-15", "API-POL-15", "API-POL-15");
        assertThat(count("audit_receipt")).isEqualTo(4);
        assertThat(count("notice_dispatch")).isEqualTo(3);
        assertThat(snapshot.execute("001").path("plannedVersions").isEmpty()).isTrue();
        reject(cancellation(5, id), "RESERVATION_INVALID", "POL_RESERVATION_INVALID");
    }

    @Test
    @DisplayName("F-POL-08 S1 선행 상품을 추가해도 뒤 예약의 가격과 공지를 유지하고 미확인 시 전체 거절한다")
    void propagate() throws Exception {
        var original = save("price", planned(1, 10, day(1200))).at("/results/0");
        var add = form(2, day(1000), week());
        reject(add, "FOLLOW_UP_UNCONFIRMED", "POL_REVIEW_INCOMPLETE");
        add.putArray("followUps")
                .addObject()
                .put("reservationId", original.path("reservationId").asString());
        var changed = save("add", add).at("/results/1");
        assertThat(changed.path("outcome").asString()).isEqualTo("RECALCULATED");
        assertThat(changed.path("versionId")).isEqualTo(original.path("versionId"));
        assertThat(changed.at("/products/0/price").asInt()).isEqualTo(1200);
        assertThat(changed.at("/products/1/productCode").asString()).isEqualTo("WEEK");
        assertThat(events("01", "changeAction")).containsExactly("REGISTER", "REGISTER", "RECALCULATE");
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH");
        assertThat(events("03", "changeAction")).isEmpty();
    }

    @Test
    @DisplayName("F-POL-08 E1 중복·삭제·판매 수 범위 위반과 중지할 상품의 가격 예약은 공지와 기존 일정을 유지한다")
    void conflicts() throws Exception {
        save("existing", planned(1, 10, day(1200)));
        reject(form(2, day(1000), day(1000)), "PRODUCT_CODE_DUPLICATE", "POL_PRODUCT_CONFLICT");
        reject(form(2, week()), "PRODUCT_CHANGE_CONFLICT", "POL_PRODUCT_CONFLICT");
        reject(form(2, day(1000).put("saleStatus", "STOPPED")), "PRODUCT_COUNT_OUT_OF_RANGE", "POL_PRODUCT_CONFLICT");
        reject(
                form(2, day(1000).put("saleStatus", "STOPPED"), week()),
                "PRODUCT_CHANGE_CONFLICT",
                "POL_PRODUCT_CONFLICT");
        var many = form(2, day(1000));
        for (int i = 0; i < 20; i++) many.withArrayProperty("products").add(week().put("productCode", "W" + i));
        reject(many, "PRODUCT_COUNT_OUT_OF_RANGE", "POL_PRODUCT_CONFLICT");
        assertThat(count("notice_dispatch")).isOne();
        assertThat(count("document_version")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-08 E1 고지 기간·90일·즉시 시행·같은 시각 충돌과 바뀐 기준을 거절한다")
    void schedule() throws Exception {
        reject(planned(1, 19, day(1500)).put("changeKind", "ADVERSE"), "NOTICE_PERIOD_SHORT", "POL_SCHEDULE_INVALID");
        reject(planned(1, 91, day(1200)), "EFFECTIVE_AT_OUT_OF_RANGE", "POL_SCHEDULE_INVALID");
        reject(planned(1, 10, day(1000), week()), "EFFECTIVE_AT_OUT_OF_RANGE", "POL_SCHEDULE_INVALID");
        reject(form(1, day(1100)), "EFFECTIVE_AT_OUT_OF_RANGE", "POL_SCHEDULE_INVALID");
        save("existing", planned(1, 10, day(1200)));
        reject(planned(2, 10, day(1300)), "SAME_TIME_DUPLICATE", "POL_SCHEDULE_INVALID");
        submit(REVIEW, "", form(1, day(1200)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_BASE_CHANGED"));
        when(db.now()).thenReturn(now.plusDays(10).toInstant());
        submit(SAVE, "stale", form(2, day(1200), week()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_BASE_CHANGED"));
        assertThat(count("outbox_event")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-08 E2 환불 기준이 없는 준비 지자체는 첫 판매를 시작할 수 없다")
    void missingRefund() throws Exception {
        statusOf("READY", true);
        jdbc.sql("DELETE FROM pass_product WHERE tenant_id='001'").update();
        jdbc.sql("UPDATE operating_rule SET refund_days=null,refund_type=null WHERE tenant_id='001'")
                .update();
        reject(form(1, day(1000)), "REFUND_RULE_MISSING", "POL_REFUND_RULE_REQUIRED");
        assertThat(count("pass_product")).isZero();
    }

    @Test
    @DisplayName("F-POL-08 E3 저장 직전 최신 상태가 바뀌거나 판정 누락·모순·무응답이면 예약과 공지를 유지한다")
    void tenantUnavailable() throws Exception {
        var id = save("price", planned(1, 10, day(1500)))
                .at("/results/0/reservationId")
                .asString();
        var request = cancellation(2, id);
        assertThat(ok(REVIEW, "", request).path("isSavable").asBoolean()).isTrue();
        for (var state : java.util.List.of("REGISTERED", "ENDED")) {
            statusOf(state, false);
            submit(REVIEW, "", request)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_SAVABLE"));
            submit(SAVE, "cancel", request)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_SAVABLE"));
        }
        statusOf("ACTIVE", null);
        submit(REVIEW, "", request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        submit(SAVE, "cancel", request).andExpect(status().isServiceUnavailable());
        statusOf("ACTIVE", false);
        submit(REVIEW, "", request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        submit(SAVE, "cancel", request).andExpect(status().isServiceUnavailable());
        when(tenant.status("001")).thenThrow(new IllegalStateException());
        submit(REVIEW, "", request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        submit(SAVE, "cancel", request)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("POL_TENANT_STATUS_UNAVAILABLE"));
        assertThat(snapshot.execute("001").path("plannedVersions").size()).isOne();
        assertThat(count("notice_dispatch")).isOne();
        assertThat(count("outbox_event")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-08 관할 밖 기준·대상 예약·후속 예약과 본문을 거절하고 요청 API대로 감사한다")
    void scope() throws Exception {
        initial.execute("002", "다른시");
        String other = snapshot.execute("002").at("/currentVersion/versionId").asString();
        jdbc.sql("INSERT INTO reservation_scope(reservation_id,tenant_id) VALUES (?,'002')")
                .param(other)
                .update();
        submit(REVIEW, "", form(1, day(1000)).put("baseVersionId", other)).andExpect(status().isForbidden());
        submit(SAVE, "foreign", cancellation(1, other)).andExpect(status().isForbidden());
        var follow = form(1, day(1000), week());
        follow.putArray("followUps").addObject().put("reservationId", other);
        submit(REVIEW, "", follow).andExpect(status().isForbidden());
        submit(SAVE, "foreign", form(1).put("tenantId", "002")).andExpect(status().isForbidden());
        assertThat(events("02", "apiId"))
                .containsExactlyInAnyOrder("API-POL-14", "API-POL-15", "API-POL-14", "API-POL-15");
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-POL-08 E1 잘못된 종류·가격·이용시간·유효기간·판매 상태와 시작 기준 변경은 입력 오류다")
    void malformed() throws Exception {
        for (var row : java.util.List.of(
                day(-1),
                day(1).put("productType", "day"),
                day(1).put("rideMinutes", 0),
                day(1).put("validityDays", 0),
                day(1).put("saleStatus", "UNKNOWN"),
                day(1).put("startsAt", "PURCHASE"),
                day(1).put("productCode", "x".repeat(41)),
                day(1).put("productName", "x".repeat(101)))) {
            submit(REVIEW, "", form(1, row))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        }
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-POL-08 같은 키의 동시 저장은 동일한 결과를 돌려주고 배포·공지·감사를 한 번만 기록한다")
    void concurrentRetry() {
        var results = ConcurrentCalls.twice(() -> save("same", planned(1, 10, day(1500))));
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results.getFirst().value()).isEqualTo(results.getLast().value());
        assertThat(count("outbox_event")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-08 E1 같은 기준에서 동시에 다른 요청을 저장하면 하나만 반영한다")
    void concurrentChange() {
        var results = ConcurrentCalls.together(
                () -> submit(SAVE, "a", planned(1, 10, day(1200)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> submit(SAVE, "b", planned(1, 15, day(1300)))
                        .andReturn()
                        .getResponse()
                        .getStatus());
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(count("outbox_event")).isEqualTo(3);
    }

    private JsonNode planClosure(int last, int days) throws Exception {
        var policy = planned(last, days);
        policy.remove("products");
        policy.putArray("directChangeItems").add("MONTHLY_OPERATING_HOURS");
        policy.putArray("directChangeMonths").add(7);
        policy.putObject("rule")
                .put("chargeUnitMinutes", 5)
                .put("unitFee", 200)
                .put("graceMinutes", 5)
                .put("theftHours", 4)
                .put("lossHours", 24)
                .put("refundDays", 7)
                .put("refundType", "NONE")
                .putArray("monthlyOperatingHours")
                .addObject()
                .put("month", 7)
                .put("isClosed", true);
        return ok("/admin/policy/policy-changes", "shared", policy).at("/results/0");
    }

    @Test
    @DisplayName("F-POL-08 A1 운영시간 예약에 상품을 추가하고 상품만 철회해도 같은 시각의 휴무는 유지한다")
    void sharedReservation() throws Exception {
        var id = planClosure(1, 10).path("reservationId").asString();
        var add = planned(2, 10, day(1400)).put("action", "ADD").put("targetReservationId", id);
        var added = save("shared", add).at("/results/0");
        assertThat(added.at("/rule/monthlyOperatingHours/0/isClosed").asBoolean())
                .isTrue();
        assertThat(added.at("/products/0/price").asInt()).isEqualTo(1400);
        reject(
                planned(4, 10, day(1200)).put("action", "ADD").put("targetReservationId", id),
                "RESERVATION_INVALID",
                "POL_RESERVATION_INVALID");
        var withdraw = planned(4, 10, day(1000)).put("action", "REPLACE").put("targetReservationId", id);
        var kept = save("withdraw", withdraw).at("/results/0");
        assertThat(kept.path("outcome").asString()).isEqualTo("REPLACED");
        assertThat(kept.at("/rule/monthlyOperatingHours/0/month").asInt()).isEqualTo(7);
        assertThat(kept.at("/products/0/price").asInt()).isEqualTo(1000);
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH", "REPLACE", "REPLACE");
    }

    @Test
    @DisplayName("F-POL-08 S1 앞 예약을 취소하면 EV-POL-01은 뒤 버전에서 이어받은 주간권을 빼고 전체 구성을 다시 보낸다")
    void cancelInheritedProduct() throws Exception {
        var first = save("first", planned(1, 10, day(1200), week())).at("/results/0");
        var later = planClosure(2, 30);
        var cancel = cancellation(3, first.path("reservationId").asString());
        cancel.putArray("followUps")
                .addObject()
                .put("reservationId", later.path("reservationId").asString());
        save("cancel", cancel);

        assertThat(events("03", "changeAction")).containsExactly("CANCEL");
        assertThat(events("03", "changeNo")).containsExactly("4");
        assertThat(events("03", "versionId"))
                .containsExactly(first.path("versionId").asString());
        assertThat(events("01", "changeAction")).containsExactly("REGISTER", "REGISTER", "RECALCULATE");
        assertThat(events("01", "changeNo")).containsExactly("2", "3", "5");
        String id = later.path("versionId").asString();
        assertThat(events("01", "versionId"))
                .containsExactly(first.path("versionId").asString(), id, id);
        var lists = events("01", "products");
        assertThat(json.readTree(lists.get(1)))
                .isEqualTo(json.createArrayNode().add(day(1200)).add(week()));
        var recalculated = json.readTree(lists.getLast());
        assertThat(recalculated).isEqualTo(json.createArrayNode().add(day(1000)));
        assertThat(snapshot.execute("001").at("/plannedVersions/0/products")).isEqualTo(recalculated);
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH", "PUBLISH", "REMOVE");
    }

    private ObjectNode withWeeklyPasses(ObjectNode request, int count) {
        var products = request.withArrayProperty("products");
        for (int i = 0; i < count; i++) products.add(week().put("productCode", "W" + i));
        return request;
    }

    private long selling(JsonNode products) {
        return products.valueStream()
                .filter(p -> "SELLING".equals(p.path("saleStatus").asString()))
                .count();
    }

    @ParameterizedTest
    @CsvSource({"0,false", "0,true", "21,false", "21,true"})
    @DisplayName("F-POL-08 E1·F-POL-10 현행 재개 후 판매 수가 범위를 벗어나면 즉시 복구도 거절하고 후속 예약 위반을 구분한다")
    void countAfterResumption(int currentCount, boolean hasLaterPlan) throws Exception {
        statusOf("PAUSED", true);
        var closure = planClosure(1, 10);
        boolean empty = currentCount == 0;
        var products = empty
                ? planned(2, 10, day(1000).put("saleStatus", "STOPPED"))
                : withWeeklyPasses(planned(2, 10, day(1000)), 20);
        var added = save(
                        "add",
                        products.put("action", "ADD")
                                .put(
                                        "targetReservationId",
                                        closure.path("reservationId").asString()))
                .at("/results/0");
        String version = added.path("versionId").asString();
        var repair = empty
                ? form(4, day(1000).put("saleStatus", "STOPPED"), week())
                : withWeeklyPasses(form(4, day(1000)), 20);
        if (!empty) ((ObjectNode) repair.at("/products/1")).put("saleStatus", "STOPPED");
        repair.put("baseVersionId", version);
        if (hasLaterPlan) {
            // 0개이면 하루권 재개와 19개 추가, 21개이면 하루권 가격 변경과 주간권 추가를 예약한다.
            var later = empty
                    ? withWeeklyPasses(planned(4, 30, day(1000)), 19)
                    : withWeeklyPasses(planned(4, 30, day(1200), week()), 20);
            var saved = save("later", later);
            repair.put("baseChangeNo", saved.path("lastChangeNo").asLong());
            repair.putArray("followUps")
                    .addObject()
                    .put("reservationId", saved.at("/results/0/reservationId").asString());
        }

        assertThat(readiness.execute("001").path("sellingProductCount").asInt()).isOne();
        var scheduled = snapshot.execute("001").at("/plannedVersions/0");
        assertThat(scheduled.path("versionId").asString()).isEqualTo(version);
        assertThat(selling(scheduled.path("products"))).isEqualTo(currentCount);
        statusOf("ACTIVE", true);
        // 저장된 시행 시각은 불변이다. 상품 검토·저장의 기준 시각을 첫 예약의 시행 시각으로 옮긴다.
        when(db.now()).thenReturn(now.plusDays(10).toInstant());

        var review = reject(repair, "PRODUCT_COUNT_OUT_OF_RANGE", "POL_PRODUCT_CONFLICT");
        assertThat(review.path("isImmediate").asBoolean()).isTrue();
        assertThat(review.at("/results/0/previousVersionId").asString()).isEqualTo(version);
        assertThat(selling(review.at("/results/0/products"))).isEqualTo(empty ? 1 : 20);
        assertThat(review.at("/conflicts/0/reservationId")).isEqualTo(added.path("reservationId"));
        assertThat(review.path("conflicts").size()).isEqualTo(hasLaterPlan ? 2 : 1);
        if (hasLaterPlan) {
            assertThat(selling(review.at("/results/1/products"))).isEqualTo(21);
            assertThat(review.at("/conflicts/1/conflictType").asString()).isEqualTo("PRODUCT_COUNT_OUT_OF_RANGE");
            assertThat(review.at("/conflicts/1/reservationId")).isEqualTo(repair.at("/followUps/0/reservationId"));
        }
    }

    @ParameterizedTest
    @CsvSource({"1000,60", "1200,60", "1000,90"})
    @DisplayName("F-POL-08 A1·E1 현행 ACTIVE 판매 재개는 단독 또는 가격·이용시간 변경 모두 예약해야 공지를 요청한다")
    void resumeSale(int price, int minutes) throws Exception {
        var stopped = save("stop", form(1, day(1000).put("saleStatus", "STOPPED"), week()));
        String base = stopped.at("/results/0/versionId").asString();
        var resumed = day(price).put("rideMinutes", minutes);
        var immediate = form(2, resumed, week()).put("baseVersionId", base);
        var refused = reject(immediate, "EFFECTIVE_AT_OUT_OF_RANGE", "POL_SCHEDULE_INVALID");
        assertThat(refused.path("isImmediate").asBoolean()).isFalse();
        assertThat(events("04", "noticeAction")).isEmpty();

        var plan = planned(2, 10, resumed, week()).put("baseVersionId", base);
        var review = ok(REVIEW, "", plan);
        assertThat(review.path("isSavable").asBoolean()).isTrue();
        assertThat(events("04", "noticeAction")).isEmpty();
        var saved = save("resume", plan);
        for (var result : java.util.List.of(review, saved)) {
            assertThat(result.path("isImmediate").asBoolean()).isFalse();
            assertThat(result.at("/results/0/status").asString()).isEqualTo("PLANNED");
            assertThat(result.at("/results/0/products/0")).isEqualTo(resumed);
        }
        assertThat(snapshot.execute("001")
                        .at("/currentVersion/products/0/saleStatus")
                        .asString())
                .isEqualTo("STOPPED");
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH");
    }

    @Test
    @DisplayName("F-POL-08 S1 앞 예약과 가격이 같아졌다가 앞 예약을 취소해도 뒤 예약이 직접 정한 가격은 유지한다")
    void retainIndividualPrice() throws Exception {
        var later = save("late", planned(1, 30, day(1200)))
                .at("/results/0/reservationId")
                .asString();
        var earlier = planned(2, 10, day(1200));
        earlier.putArray("followUps").addObject().put("reservationId", later);
        var saved = save("early", earlier);
        var cancel = cancellation(5, saved.at("/results/0/reservationId").asString());
        cancel.putArray("followUps").addObject().put("reservationId", later);
        var after = save("cancel", cancel);
        assertThat(after.at("/results/1/products/0/price").asInt()).isEqualTo(1200);
        assertThat(after.at("/results/1/isRenotice").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("F-POL-08 A1 새 예약의 시행 직전 가격과 비교해 원래 가격으로 복귀하는 변경도 예약한다")
    void scheduledPriceReturn() throws Exception {
        save("increase", planned(1, 10, day(1200)));
        reject(planned(2, 20, day(1200), week()), "EFFECTIVE_AT_OUT_OF_RANGE", "POL_SCHEDULE_INVALID");
        var back = save("return", planned(2, 20, day(1000)));
        assertThat(back.path("isImmediate").asBoolean()).isFalse();
        assertThat(back.at("/results/0/products/0/price").asInt()).isEqualTo(1000);
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH", "PUBLISH");
    }

    @Test
    @DisplayName("F-POL-08 E1 상품 변경 없이 원문만 바꿔 즉시 시행할 수 없다")
    void noProductChange() throws Exception {
        reject(
                form(1, day(1000)).put("body", "다른 원문").put("summary", "다른 요약"),
                "PRODUCT_CHANGE_CONFLICT",
                "POL_PRODUCT_CONFLICT");
    }

    @Test
    @DisplayName("F-POL-08 A1 상품 단독 예약에서 변경을 모두 철회하면 예약을 취소하고 공지를 내린다")
    void emptyReplacement() throws Exception {
        var id = save("plan", planned(1, 10, day(1200)))
                .at("/results/0/reservationId")
                .asString();
        var result = save(
                "withdraw", planned(2, 10, day(1000)).put("action", "REPLACE").put("targetReservationId", id));
        assertThat(result.at("/results/0/outcome").asString()).isEqualTo("CANCELLED");
        assertThat(events("04", "noticeAction")).containsExactly("PUBLISH", "REMOVE");
        assertThat(events("03", "changeAction")).containsExactly("CANCEL");
    }

    @Test
    @DisplayName("F-POL-08 E1 즉시 추가 뒤 후속 예약에서만 21개가 되면 전체를 거절한다")
    void futureCount() throws Exception {
        var id = save("plan", planned(1, 10, day(1200), week()))
                .at("/results/0/reservationId")
                .asString();
        var many = form(2, day(1000));
        for (int i = 0; i < 19; i++) many.withArrayProperty("products").add(week().put("productCode", "W" + i));
        many.putArray("followUps").addObject().put("reservationId", id);
        reject(many, "PRODUCT_COUNT_OUT_OF_RANGE", "POL_PRODUCT_CONFLICT");
        assertThat(count("notice_dispatch")).isOne();
    }

    @Test
    @DisplayName("F-POL-11·07·08 준비 지자체 MASTER가 기본 정책에 환불 기준을 등록한 뒤 첫 이용권을 판매한다")
    void firstSaleFromInitialPolicy() throws Exception {
        initial.execute("002", "두번째시");
        when(tenant.status("002"))
                .thenReturn(ApiResponse.of(new TenantClient.Status("002", "READY", flags("READY", true))));
        var base = snapshot.execute("002").at("/currentVersion/versionId").asString();
        var request = json.createObjectNode()
                .put("action", "REGISTER")
                .put("baseVersionId", base)
                .put("baseChangeNo", 1)
                .put("body", "판매 정책 원문")
                .put("summary", "요금과 환불 기준");
        request.putArray("directChangeItems").add("FARE").add("REFUND");
        request.putObject("rule")
                .put("chargeUnitMinutes", 5)
                .put("unitFee", 200)
                .put("graceMinutes", 5)
                .put("theftHours", 4)
                .put("lossHours", 24)
                .put("refundDays", 10)
                .put("refundType", "PRORATED");
        when(db.now()).thenReturn(now.plusSeconds(1).toInstant());
        var response = masterSave("/admin/policy/policy-changes", request);
        when(db.now()).thenReturn(now.plusSeconds(2).toInstant());
        var sale = form(2, day(1000))
                .put("baseVersionId", response.at("/results/0/versionId").asString());
        var saved = masterSave(SAVE, sale);
        assertThat(saved.path("isImmediate").asBoolean()).isTrue();
        assertThat(saved.at("/results/0/rule/refundType").asString()).isEqualTo("PRORATED");
        assertThat(saved.at("/results/0/body").asString()).isEqualTo("판매 정책 원문");
        assertThat(snapshot.execute("002")
                        .at("/currentVersion/products/0/price")
                        .asInt())
                .isEqualTo(1000);
        assertThat(snapshot.execute("001").path("lastChangeNo").asInt()).isOne();
    }

    private JsonNode masterSave(String path, ObjectNode request) throws Exception {
        var result = mvc.perform(post(path)
                        .with(fromGateway()
                                .user(UserRole.TENANT_MASTER, "master")
                                .userTenant(new TenantId("002")))
                        .header("Idempotency-Key", "first")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    @Test
    @DisplayName("F-POL-08 E3 검토 후 준비에서 활성으로 바뀌면 이용 시간 변경을 즉시 시행하지 않는다")
    void latestStatusAtSave() throws Exception {
        statusOf("READY", true);
        var request = form(1, day(1000).put("rideMinutes", 30));
        assertThat(ok(REVIEW, "", request).path("isImmediate").asBoolean()).isTrue();
        statusOf("ACTIVE", true);
        submit(SAVE, "duration", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_SCHEDULE_INVALID"));
        assertThat(count("outbox_event")).isZero();
        assertThat(snapshot.execute("001")
                        .at("/currentVersion/products/0/rideMinutes")
                        .asInt())
                .isEqualTo(60);
    }
}
