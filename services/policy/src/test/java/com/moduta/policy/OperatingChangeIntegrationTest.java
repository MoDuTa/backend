package com.moduta.policy;

import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.policy.application.notice.RetryNotices;
import com.moduta.policy.application.operating.CreateInitialPolicy;
import com.moduta.policy.application.operatingquery.ReadOperatingSnapshot;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.event.consume.PolicyNoticeProcessedHandler;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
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
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07 운영시간 변경 검토·일괄 저장, F-POL-14 사본 대조 */
@IntegrationTest
@AutoConfigureMockMvc
@SpringBootTest(properties = {"moduta.policy.notice.general-days=5", "moduta.policy.notice.adverse-days=20"})
class OperatingChangeIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReadOperatingSnapshot snapshot;

    @Autowired
    CreateInitialPolicy initial;

    @Autowired
    RetryNotices retry;

    @Autowired
    PolicyNoticeProcessedHandler replies;

    @MockitoBean
    TenantClient tenant;

    @MockitoBean
    DatabaseTime db;

    private static final String REVIEW = "/admin/policy/policy-change-reviews";
    private static final String SAVE = "/admin/policy/policy-changes";
    private static final String ITEM = "MONTHLY_OPERATING_HOURS";
    private static final String FIELD = "monthlyOperatingHours";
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

    private ObjectNode form(int last, int days, int... months) {
        ObjectNode request = (ObjectNode) json.readTree("""
            {"action":"REGISTER","baseVersionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632011","body":"운영시간 변경 전문","summary":"운영시간 변경",
             "changeKind":"GENERAL","directChangeItems":["MONTHLY_OPERATING_HOURS"],
             "rule":{"chargeUnitMinutes":5,"unitFee":200,"graceMinutes":5,"feeCap":null,
             "theftHours":4,"lossHours":24,"refundType":"NONE","refundDays":7}}
            """);
        request.put("baseChangeNo", last);
        request.put("effectiveAt", now.plusDays(days).toString());
        var direct = request.putArray("directChangeMonths");
        var hours = rule(request).putArray(FIELD);
        for (var month : months) {
            direct.add(month);
            hours.addObject().put("month", month).put("startTime", "06:00").put("endTime", "22:00");
        }
        return request;
    }

    private ObjectNode rule(ObjectNode request) {
        return (ObjectNode) request.path("rule");
    }

    private ObjectNode cancel(int last, String target) {
        return json.createObjectNode()
                .put("action", "CANCEL")
                .put("baseVersionId", "0193d4e7-1da0-7fa4-a501-f4c7b1632011")
                .put("baseChangeNo", last)
                .put("targetReservationId", target);
    }

    private ResultActions submit(String path, String key, ObjectNode request) throws Exception {
        var call = post(path)
                .with(fromGateway().user(UserRole.TENANT_MASTER, "operator").userTenant(new TenantId("001")))
                .contentType("application/json")
                .content(json.writeValueAsBytes(request));
        if (path.startsWith(SAVE)) call.header("Idempotency-Key", key);
        return mvc.perform(call);
    }

    private JsonNode save(String key, ObjectNode request) throws Exception {
        return json.readTree(submit(SAVE, key, request)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private int events() {
        return jdbc.sql("SELECT count(*) FROM outbox_event")
                .query(Integer.class)
                .single();
    }

    private JsonNode payload(int no) {
        return json.readTree(jdbc.sql(
                        "SELECT payload::text FROM outbox_event WHERE event_type='EV-POL-01' AND (payload->>'changeNo')::int=?")
                .param(no)
                .query(String.class)
                .single());
    }

    @Test
    @DisplayName("F-POL-07 기본 검토는 저장하지 않고 정렬한 운영시간을 사본·공지·감사와 함께 저장한다")
    void reviewAndSave() throws Exception {
        var request = form(1, 5, 12, 1);
        submit(REVIEW, "", request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isSavable").value(true))
                .andExpect(jsonPath("$.data.results[0].rule.monthlyOperatingHours[0].month")
                        .value(1));
        assertThat(events()).isZero();
        var saved = save("once", request);
        assertThat(saved.path("lastChangeNo").asLong()).isEqualTo(2);
        var planned = snapshot.execute("001").path("plannedVersions").path(0);
        assertThat(planned.path(FIELD))
                .isEqualTo(payload(2).path(FIELD))
                .isEqualTo(saved.at("/results/0/rule/monthlyOperatingHours"));
        assertThat(planned.at("/products/0/productCode").asString()).isEqualTo("DAY");
        assertThat(events()).isEqualTo(3);
        assertThat(save("once", request)).isEqualTo(saved);
        verify(tenant, times(2)).status("001");
        submit(SAVE, "once", form(1, 5, 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_KEY_CONFLICT"));
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 A1 준비 지자체의 첫 요금·월별 설정은 즉시 시행하고 기존 형식의 요금 변경에서 보존한다")
    void immediateAndLegacy() throws Exception {
        statusOf("READY", true);
        var request = form(1, 0, 6);
        request.remove("effectiveAt");
        request.remove("changeKind");
        var saved = save("immediate", request);
        assertThat(saved.path("isImmediate").asBoolean()).isTrue();
        assertThat(events()).isEqualTo(2);
        var legacy = form(2, 0);
        legacy.put("baseVersionId", saved.at("/results/0/versionId").asString());
        legacy.remove("effectiveAt");
        legacy.remove("directChangeMonths");
        legacy.putArray("directChangeItems").add("FARE");
        rule(legacy).remove(FIELD);
        rule(legacy).put("unitFee", 300);
        var second = save("legacy", legacy);
        assertThat(second.at("/results/0/rule/monthlyOperatingHours/0/month").asInt())
                .isEqualTo(6);
        assertThat(payload(3).path(FIELD)).isEqualTo(payload(2).path(FIELD));
        assertThat(jdbc.sql(
                                "SELECT unit_fee FROM operating_rule WHERE version_id='0193d4e7-1da0-7fa4-a501-f4c7b1632011'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("F-POL-11·07 첫 정책에서 준비 지자체가 필수 요금과 운영시간을 함께 설정할 수 있다")
    void firstAdminChange() throws Exception {
        initial.execute("002", "두번째시");
        when(tenant.status("002"))
                .thenReturn(ApiResponse.of(new TenantClient.Status("002", "READY", flags("READY", true))));
        var request = form(1, 0, 2);
        request.put(
                "baseVersionId",
                snapshot.execute("002").at("/currentVersion/versionId").asString());
        request.remove("effectiveAt");
        request.putArray("directChangeItems").add("FARE").add(ITEM);
        rule(request).putNull("refundDays").putNull("refundType");
        mvc.perform(post(SAVE)
                        .with(fromGateway()
                                .user(UserRole.TENANT_GENERAL, "actor2")
                                .userTenant(new TenantId("002")))
                        .header("Idempotency-Key", "first")
                        .contentType("application/json")
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isImmediate").value(true));
        // EV-TNT-01이 새 봉투로 늦게 전달되어도 관리자가 설정한 시간을 덮어쓰지 않는다.
        initial.execute("002", "두번째시");
        assertThat(snapshot.execute("002").path("lastChangeNo").asInt()).isEqualTo(2);
        assertThat(snapshot.execute("002")
                        .at("/currentVersion/monthlyOperatingHours/0/month")
                        .asInt())
                .isEqualTo(2);
        assertThat(snapshot.execute("001")
                        .at("/currentVersion/monthlyOperatingHours")
                        .size())
                .isZero();
    }

    @Test
    @DisplayName("F-POL-07 A2 6월 예약 취소 뒤 7월을 유지하고 재계산한 버전은 재공지하지 않는다")
    void cancelEarlierMonth() throws Exception {
        String june = save("a", form(1, 7, 6)).at("/results/0/reservationId").asString();
        var july = form(2, 14, 7, 6);
        july.putArray("directChangeMonths").add(7);
        var before = save("b", july);
        var cancellation = cancel(3, june);
        confirm(cancellation, before.at("/results/0/reservationId").asString());
        var after = save("c", cancellation);
        assertThat(after.at("/results/1/outcome").asString()).isEqualTo("RECALCULATED");
        assertThat(after.at("/results/1/versionId")).isEqualTo(before.at("/results/0/versionId"));
        assertThat(payload(5).path(FIELD).size()).isOne();
        assertThat(payload(5).at("/monthlyOperatingHours/0/month").asInt()).isEqualTo(7);
        assertThat(snapshot.execute("001").at("/plannedVersions/0/monthlyOperatingHours"))
                .isEqualTo(payload(5).path(FIELD));
        assertThat(jdbc.sql("SELECT count(*) FROM notice_dispatch")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 A2 같은 시각 다른 달 추가·일부 해제는 취소와 교체를 연속 순서로 기록한다")
    void addAndReplace() throws Exception {
        var first = save("a", form(1, 7, 6));
        var id = first.at("/results/0/reservationId").asString();
        var add = form(2, 7, 7, 6).put("action", "ADD").put("targetReservationId", id);
        add.putArray("directChangeMonths").add(7);
        var both = save("b", add);
        assertThat(both.path("lastChangeNo").asInt()).isEqualTo(4);
        assertThat(payload(4).path(FIELD).size()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT payload->>'replacedByVersionId' FROM outbox_event WHERE event_type='EV-POL-03'")
                        .query(String.class)
                        .single())
                .isEqualTo(payload(4).path("versionId").asString());
        var replace = form(4, 9, 6).put("action", "REPLACE").put("targetReservationId", id);
        replace.putArray("directChangeMonths").add(6).add(7);
        save("c", replace);
        assertThat(payload(6).path(FIELD).size()).isOne();
        assertThat(payload(6).at("/monthlyOperatingHours/0/month").asInt()).isEqualTo(6);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_receipt")
                        .query(Integer.class)
                        .single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-POL-07 S1 같은 달의 기준이 바뀐 뒤 예약은 재검토 없이 교체하지 않는다")
    void needsConfirmation() throws Exception {
        var later = form(1, 21, 6);
        ((ObjectNode) later.at("/rule/monthlyOperatingHours/0")).put("startTime", "09:00");
        var id = save("a", later).at("/results/0/reservationId").asString();
        var earlier = form(2, 10, 6);
        submit(REVIEW, "", earlier)
                .andExpect(jsonPath("$.data.results[1].needsConfirmation").value(true));
        submit(SAVE, "b", earlier)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_REVIEW_INCOMPLETE"));
        assertThat(events()).isEqualTo(3);
        earlier.putArray("followUps").addObject().put("reservationId", id);
        var result = save("c", earlier);
        assertThat(result.at("/results/1/outcome").asString()).isEqualTo("REPLACED");
        assertThat(payload(5).at("/monthlyOperatingHours/0/startTime").asString())
                .isEqualTo("09:00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REGISTERED", "ENDED"})
    @DisplayName("F-POL-07 E1 등록 대기·운영 종료는 변경을 거절한다")
    void closedTenant(String state) throws Exception {
        statusOf(state, false);
        submit(SAVE, "denied", form(1, 7, 6))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_SAVABLE"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 E2 판정 누락·모순·타 관할 응답과 무응답에서는 저장하지 않는다")
    void unavailable() throws Exception {
        statusOf("ACTIVE", null);
        var request = form(1, 7, 6);
        submit(SAVE, "missing", request).andExpect(status().isServiceUnavailable());
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001", "ACTIVE", flags("ACTIVE", true).put("isRentalAllowed", false))));
        submit(SAVE, "inconsistent", request).andExpect(status().isServiceUnavailable());
        statusOf("ACTIVE", false);
        submit(SAVE, "wrong", request).andExpect(status().isServiceUnavailable());
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status("002", "READY", flags("READY", true))));
        submit(SAVE, "0193d4e7-1da0-7fa4-a501-f4c7b1632061", request).andExpect(status().isServiceUnavailable());
        when(tenant.status("001")).thenThrow(new IllegalStateException());
        submit(SAVE, "failed", request).andExpect(status().isServiceUnavailable());
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 E3 월·시간 형식, 중복·미지정과 전체 구성 불일치 거절")
    void rejectBadTime() throws Exception {
        var bad = form(1, 7, 6);
        ((ObjectNode) bad.at("/rule/monthlyOperatingHours/0")).put("startTime", "08:60");
        submit(SAVE, "a", bad)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POL_INVALID_INPUT"));
        submit(SAVE, "b", form(1, 7, 6, 6)).andExpect(status().isBadRequest());
        var missing = form(1, 7, 6);
        rule(missing).remove(FIELD);
        submit(SAVE, "c", missing).andExpect(status().isBadRequest());
        var mismatch = form(1, 7, 6, 8);
        mismatch.putArray("directChangeMonths").add(6);
        submit(REVIEW, "", mismatch)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("RULE_MISMATCH"));
        submit(SAVE, "d", mismatch)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_RULE_MISMATCH"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 E3 고지 기간, 예약 충돌, 잘못된 예약과 환불 기준 누락을 검토·저장 모두 차단한다")
    void conflicts() throws Exception {
        submit(SAVE, "short", form(1, 19, 4).put("changeKind", "ADVERSE"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_SCHEDULE_INVALID"));
        submit(SAVE, "long", form(1, 91, 4)).andExpect(status().isConflict());
        submit(SAVE, "badId", cancel(1, "0193d4e7-1da0-7fa4-a501-f4c7b1632081"))
                .andExpect(jsonPath("$.code").value("POL_RESERVATION_INVALID"));
        var refund = form(1, 6, 4);
        refund.putArray("directChangeItems").add(ITEM).add("REFUND");
        rule(refund).putNull("refundDays").putNull("refundType");
        submit(REVIEW, "", refund)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("REFUND_RULE_MISSING"))
                .andExpect(jsonPath("$.data.conflicts[0].reservationId").value(nullValue()));
        submit(SAVE, "refund", refund).andExpect(jsonPath("$.code").value("POL_REFUND_RULE_REQUIRED"));
        save("ok", form(1, 20, 4).put("changeKind", "ADVERSE"));
        submit(SAVE, "dup", form(2, 20, 4)).andExpect(jsonPath("$.code").value("POL_SCHEDULE_INVALID"));
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 E3 같은 기준에서 동시에 저장하면 한 번만 성공하고 나머지는 최신 버전 재조회")
    void conflictBetweenWriters() {
        var results = ConcurrentCalls.together(
                () -> submit(SAVE, "a", form(1, 8, 1)).andReturn().getResponse().getStatus(),
                () -> submit(SAVE, "b", form(1, 8, 2)).andReturn().getResponse().getStatus());
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results).extracting(ConcurrentCalls.Outcome::value).containsExactlyInAnyOrder(200, 409);
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 E1 Tenant 404는 확인 실패와 구분해 저장 불가로 응답한다")
    void missingTenant() throws Exception {
        when(tenant.status("001"))
                .thenThrow(
                        com.moduta.common.core.error.RemoteCallException.error("tenant", 404, "TNT_TENANT_NOT_FOUND"));
        submit(SAVE, "not-found", form(1, 8, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_TENANT_NOT_SAVABLE"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 S1 후속 예약이 비울 시각으로 앞 예약을 옮겨도 교체 순서는 연속이다")
    void reuseVacatedTime() throws Exception {
        String first =
                save("june", form(1, 10, 6)).at("/results/0/reservationId").asString();
        var later = form(2, 20, 6);
        ((ObjectNode) later.at("/rule/monthlyOperatingHours/0")).put("startTime", "09:00");
        String second = save("later", later).at("/results/0/reservationId").asString();
        var moved = form(3, 20, 6).put("action", "REPLACE").put("targetReservationId", first);
        ((ObjectNode) moved.at("/rule/monthlyOperatingHours/0")).put("startTime", "07:00");
        moved.putArray("followUps")
                .addObject()
                .put("reservationId", second)
                .put("effectiveAt", now.plusDays(30).toString());
        submit(REVIEW, "", moved).andExpect(jsonPath("$.data.isSavable").value(true));
        var saved = save("move", moved);
        assertThat(saved.path("lastChangeNo").asInt()).isEqualTo(7);
        assertThat(payload(5).at("/monthlyOperatingHours/0/startTime").asString())
                .isEqualTo("07:00");
        assertThat(payload(7).at("/monthlyOperatingHours/0/startTime").asString())
                .isEqualTo("09:00");
        assertThat(jdbc.sql("SELECT action FROM policy_change WHERE change_no > 3 ORDER BY change_no")
                        .query(String.class)
                        .list())
                .containsExactly("CANCEL", "REPLACE", "CANCEL", "REPLACE");
    }

    @Test
    @DisplayName("F-POL-07 A2 직전 시간표와 원문으로 되돌아가면 남은 변경이 없어 예약을 철회한다")
    void emptyReplacementCancels() throws Exception {
        var id = save("first", form(1, 10, 6)).at("/results/0/reservationId").asString();
        var restore = form(2, 10, 6)
                .put("action", "REPLACE")
                .put("targetReservationId", id)
                .put("body", "기본");
        rule(restore).putArray(FIELD);
        var result = save("restore", restore);
        assertThat(result.at("/results/0/outcome").asString()).isEqualTo("CANCELLED");
        assertThat(result.path("lastChangeNo").asInt()).isEqualTo(3);
        assertThat(snapshot.execute("001").path("plannedVersions").size()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 S1 정책과 상품 예약을 취소하면 뒤 예약에서 직접 바꾼 상품만 남는다")
    void preserveOnlyDirectProductChanges() throws Exception {
        jdbc.sql("""
            INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
            VALUES ('001','0193d4e7-1da0-7fa4-a501-f4c7b1632011','MONTH','월간권','MONTH',2000,60,30,'SELLING')
            """).update();
        var a = save("a", form(1, 10, 6)).path("results").path(0);
        jdbc.sql("UPDATE pass_product SET price=1200 WHERE version_id=? AND product_code='DAY'")
                .param(a.path("versionId").asString())
                .update();
        markProductChange(a.path("versionId").asString());
        var b = form(2, 20, 6, 7);
        b.putArray("directChangeMonths").add(7);
        var second = save("b", b).at("/results/0");
        var id = second.path("versionId").asString();
        assertThat(payload(3).at("/products/0/price").asInt()).isEqualTo(1200);
        jdbc.sql("UPDATE pass_product SET price=2200 WHERE version_id=? AND product_code='MONTH'")
                .param(id)
                .update();
        markProductChange(id);
        var cancellation = cancel(3, a.path("reservationId").asString());
        confirm(cancellation, second.path("reservationId").asString());
        save("cancel", cancellation);
        assertThat(payload(5).at("/products/0/price").asInt()).isEqualTo(1000);
        assertThat(payload(5).at("/products/1/price").asInt()).isEqualTo(2200);
    }

    // F-POL-08에서 같은 예약에 상품 조건을 추가한 상태를 준비한다.
    private void markProductChange(String version) {
        jdbc.sql("""
            UPDATE document_version SET direct_changes=jsonb_set(direct_changes,'{directChangeItems}',
               '["MONTHLY_OPERATING_HOURS","PRODUCTS"]'::jsonb) WHERE tenant_id='001' AND version_id=?
            """).param(version).update();
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 판매 재개를 취소하면 후속 가격 변경이 중지 상품에 적용되므로 전체 거절한다")
    void priceChangeWhileStopped() throws Exception {
        jdbc.sql("""
            INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
            VALUES ('001','0193d4e7-1da0-7fa4-a501-f4c7b1632011','MONTH','월간권','MONTH',2000,60,30,'STOPPED')
            """).update();
        var first = save("first", form(1, 10, 6)).at("/results/0");
        String firstId = first.path("versionId").asString();
        jdbc.sql("UPDATE pass_product SET sale_status='SELLING' WHERE version_id=? AND product_code='MONTH'")
                .param(firstId)
                .update();
        markProductChange(firstId);
        var request = form(2, 20, 6, 7);
        request.putArray("directChangeMonths").add(7);
        var secondId = save("second", request).at("/results/0/versionId").asString();
        jdbc.sql("UPDATE pass_product SET price=2200 WHERE version_id=? AND product_code='MONTH'")
                .param(secondId)
                .update();
        markProductChange(secondId);
        var cancelFirst = cancel(3, first.path("reservationId").asString());
        submit(REVIEW, "", cancelFirst)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("PRODUCT_CHANGE_CONFLICT"));
        submit(SAVE, "cancel", cancelFirst)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_PRODUCT_CONFLICT"));
        assertThat(events()).isEqualTo(6);
        assertThat(snapshot.execute("001").path("plannedVersions").size()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-07 E3 검토한 준비 지자체가 활성으로 바뀌면 고지 없이 즉시 시행하지 않는다")
    void changesBetweenReviewAndSave() throws Exception {
        statusOf("READY", true);
        var request = form(1, 0, 4);
        request.remove("effectiveAt");
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isImmediate").value(true));
        statusOf("ACTIVE", true);
        submit(SAVE, "late", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_SCHEDULE_INVALID"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("R-POL-01 다른 지자체의 기준 버전·예약·요청 관할은 저장 전에 거절하고 접근 거부를 기록한다")
    void rejectsCrossTenantChanges() throws Exception {
        initial.execute("002", "두번째시");
        String other = snapshot.execute("002").at("/currentVersion/versionId").asString();
        jdbc.sql(
                        "INSERT INTO reservation_scope(reservation_id,tenant_id) VALUES ('0193d4e7-1da0-7fa4-a501-f4c7b1632061','002')")
                .update();
        submit(SAVE, "0193d4e7-1da0-7fa4-a501-f4c7b1632011", form(1, 10, 6).put("baseVersionId", other))
                .andExpect(status().isForbidden());
        var foreign = form(1, 10, 6);
        foreign.putArray("followUps").addObject().put("reservationId", "0193d4e7-1da0-7fa4-a501-f4c7b1632061");
        submit(REVIEW, "", foreign).andExpect(status().isForbidden());
        submit(SAVE, "target", cancel(1, "0193d4e7-1da0-7fa4-a501-f4c7b1632061"))
                .andExpect(status().isForbidden());
        submit(SAVE, "body", form(1, 10, 6).put("tenantId", "002")).andExpect(status().isForbidden());
        submit(SAVE + "?tenantId=002", "query", form(1, 10, 6)).andExpect(status().isForbidden());
        assertThat(jdbc.sql("""
            SELECT count(*) FROM outbox_event WHERE event_type='EV-POL-02' AND tenant_id='002'
            AND payload->>'auditType'='ACCESS_DENIED'
            """).query(Integer.class).single()).isEqualTo(5);
        assertThat(jdbc.sql("SELECT count(*) FROM policy_change WHERE tenant_id='001'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-POL-07 기존 형식으로 요금을 교체할 때 예약에 직접 설정한 월은 유지한다")
    void legacyReplacement() throws Exception {
        var id = save("plan", form(1, 10, 6)).at("/results/0/reservationId").asString();
        var change = form(2, 10).put("action", "REPLACE").put("targetReservationId", id);
        change.putArray("directChangeItems").add("FARE");
        change.remove("directChangeMonths");
        rule(change).remove(FIELD);
        rule(change).put("unitFee", 300);
        var result = save("replace", change);
        assertThat(result.at("/results/0/rule/unitFee").asInt()).isEqualTo(300);
        assertThat(payload(4).path(FIELD)).isEqualTo(payload(2).path(FIELD));
    }

    @Test
    @DisplayName("F-POL-07 A2 구형 화면에서 요금 변경만 철회할 때 같은 예약의 시간표가 유지된다")
    void legacyWithdrawsFareOnly() throws Exception {
        var both = form(1, 10, 6);
        both.putArray("directChangeItems").add(ITEM).add("FARE");
        rule(both).put("unitFee", 300);
        var id = save("first", both).at("/results/0/reservationId").asString();
        var removeFare = form(2, 10).put("action", "REPLACE").put("targetReservationId", id);
        removeFare.putArray("directChangeItems");
        removeFare.remove("directChangeMonths");
        rule(removeFare).remove(FIELD);
        var result = save("remove-fare", removeFare);
        assertThat(result.at("/results/0/outcome").asString()).isEqualTo("REPLACED");
        assertThat(payload(4).path("unitFee").asInt()).isEqualTo(200);
        assertThat(payload(4).path(FIELD)).isEqualTo(payload(2).path(FIELD));
    }

    @Test
    @DisplayName("F-POL-07 S1 동일한 예약을 교체 요청해도 고지 기간과 공지·버전은 그대로다")
    void unchangedReservation() throws Exception {
        var first = save("first", form(1, 10, 6)).at("/results/0");
        when(db.now()).thenReturn(now.plusDays(9).toInstant());
        var same = form(2, 10, 6)
                .put("action", "REPLACE")
                .put("targetReservationId", first.path("reservationId").asString());
        submit(REVIEW, "", same)
                .andExpect(jsonPath("$.data.isSavable").value(true))
                .andExpect(jsonPath("$.data.results[0].outcome").value("KEPT"));
        var result = save("keep", same);
        assertThat(result.path("lastChangeNo").asInt()).isEqualTo(2);
        assertThat(result.at("/results/0/versionId")).isEqualTo(first.path("versionId"));
        assertThat(result.at("/results/0/changeNo").isNull()).isTrue();
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 API-TNT-29 종료 예정 시각 경과는 자산 등록에만 반영하며 실제 종료 전에는 저장 가능하다")
    void endingReservation() throws Exception {
        var flags = flags("ACTIVE", true).put("isAssetRegistrationAllowed", false);
        var pending = new TenantClient.Reservation("ENDED", now.toInstant());
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status("001", "ACTIVE", flags, pending, now.toInstant())));
        submit(REVIEW, "", form(1, 10, 6))
                .andExpect(jsonPath("$.data.isSavable").value(true));
        save("allowed", form(1, 10, 6));
        when(tenant.status("001"))
                .thenReturn(ApiResponse.of(new TenantClient.Status(
                        "001", "ACTIVE", flags, pending, now.minusSeconds(1).toInstant())));
        submit(SAVE, "inconsistent", form(2, 9, 5)).andExpect(status().isServiceUnavailable());
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 S1 E1 검토 뒤 예약이 시행되면 변경 순서가 같아도 저장할 수 없다")
    void previouslyPlannedIsNowEffective() throws Exception {
        save("june", form(1, 10, 6));
        var request = form(2, 20, 6, 7);
        request.putArray("directChangeMonths").add(7);
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isSavable").value(true));
        when(db.now()).thenReturn(now.plusDays(10).toInstant());
        submit(SAVE, "late", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_BASE_CHANGED"));
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 다른 예약에 대한 확인은 거절하며 공지·사본을 남기지 않는다")
    void unexpectedConfirmation() throws Exception {
        var request = form(1, 10, 6);
        request.putArray("followUps").addObject().put("reservationId", "0193d4e7-1da0-7fa4-a501-f4c7b1632008");
        submit(SAVE, "bad-confirm", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_REVIEW_INCOMPLETE"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 활성 지자체의 판매 상품이 없거나 20개를 넘으면 거절한다")
    void productCount() throws Exception {
        jdbc.sql("UPDATE pass_product SET sale_status='STOPPED' WHERE tenant_id='001'")
                .update();
        submit(REVIEW, "", form(1, 10, 6))
                .andExpect(jsonPath("$.data.conflicts[1].conflictType").value("PRODUCT_COUNT_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.data.conflicts[1].reservationId").value(nullValue()));
        submit(SAVE, "none", form(1, 10, 6)).andExpect(jsonPath("$.code").value("POL_PRODUCT_CONFLICT"));
        jdbc.sql("""
            INSERT INTO pass_product(tenant_id,version_id,product_code,product_name,product_type,price,ride_minutes,validity_days,sale_status)
            SELECT tenant_id,version_id,'DAY'||n,'하루권'||n,'DAY',1000,60,1,'SELLING'
            FROM operating_rule CROSS JOIN generate_series(1,21) AS n WHERE tenant_id='001'
            """).update();
        submit(SAVE, "many", form(1, 10, 6)).andExpect(jsonPath("$.code").value("POL_PRODUCT_CONFLICT"));
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-16 운영 종료로 내린 공지는 재요청 때 종료 사유를 유지하고 회신 후 중단한다")
    void retryTermination() throws Exception {
        var plan = save("start", form(1, 10, 6)).at("/results/0");
        String version = plan.path("versionId").asString();
        // 지자체 종료 처리에서 남긴 원장과 회신이 없는 내림 요청을 재현한다.
        jdbc.sql("""
                UPDATE document_version SET recorded_status='CANCELLED', cancelled_at=?, cancel_reason='TERMINATE'
                WHERE tenant_id='001' AND version_id=?
                """).param(now).param(version).update();
        jdbc.sql("""
                INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                VALUES ('end','001',?,3,'TERMINATE')
                """).param(version).update();
        jdbc.sql("""
                INSERT INTO notice_dispatch(change_id,tenant_id,reservation_id,version_id,change_no,action,first_requested_at,next_attempt_at)
                VALUES ('end','001',?,?,3,'REMOVE',?,?)
                """)
                .param(plan.path("reservationId").asString())
                .param(version)
                .param(now)
                .param(now.plusMinutes(1))
                .update();

        NoticeOutbox.markSent(jdbc);
        when(db.now()).thenReturn(now.plusMinutes(1).toInstant());
        assertThat(retry.execute()).isEqualTo(2);
        var payload = jdbc.sql("""
                SELECT payload FROM outbox_event WHERE event_type='EV-POL-04' AND tenant_id='001'
                  AND message_key='001' AND payload->>'noticeAction'='REMOVE'
                """)
                .query((rs, i) -> (ObjectNode) json.readTree(rs.getString(1)))
                .single();
        assertThat(payload.path("removeReason").asString()).isEqualTo("TENANT_ENDED");
        assertThat(payload.path("effectiveAt").isNull()).isTrue();
        payload.retain("reservationId", "versionId", "changeNo", "noticeAction", "tenantId");
        payload.put("result", "DONE").put("processedAt", now.toString()).putNull("noticeId");
        replies.handle(new EventEnvelope(UUID.randomUUID(), "EV-NTF-01", 1, now, "001", payload));
        NoticeOutbox.markSent(jdbc);
        when(db.now()).thenReturn(now.plusMinutes(2).toInstant());
        assertThat(retry.execute()).isOne();
        assertThat(jdbc.sql("SELECT action FROM notice_dispatch WHERE tenant_id='001' AND completed_at IS NULL")
                        .query(String.class)
                        .single())
                .isEqualTo("PUBLISH");
    }

    @Test
    @DisplayName("F-POL-07 지자체 이름이 바뀌면 재요청 제목에 최신 이름 사본을 사용하고 업무 키와 요약은 유지한다")
    void renamedTenant() throws Exception {
        save("start", form(1, 10, 6));
        jdbc.sql("UPDATE tenant_snapshot SET tenant_name='새가람시', info_change_no=2 WHERE tenant_id='001'")
                .update();
        NoticeOutbox.markSent(jdbc);
        when(db.now()).thenReturn(now.plusMinutes(1).toInstant());
        assertThat(retry.execute()).isOne();
        assertThat(jdbc.sql("""
                SELECT count(*) FROM outbox_event
                WHERE event_type='EV-POL-04' AND tenant_id='001'
                GROUP BY payload - 'tenantName'
                HAVING count(DISTINCT payload->>'tenantName')=2 AND bool_or(payload->>'tenantName'='새가람시')
                """).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-POL-07 EV-POL-04 지역 공지 재요청은 지자체 키와 게시·교체·내림별 원문을 유지한다")
    void retryLocalNotices() throws Exception {
        var id = save("start", form(1, 10, 6)).at("/results/0/reservationId").asString();
        save(
                "move",
                form(2, 15, 6)
                        .put("action", "REPLACE")
                        .put("targetReservationId", id)
                        .put("summary", "변경한 일정"));
        save("cancel", cancel(4, id));
        NoticeOutbox.markSent(jdbc);
        when(db.now()).thenReturn(now.plusMinutes(1).toInstant());
        assertThat(retry.execute()).isEqualTo(3);
        assertThat(jdbc.sql("""
                SELECT payload->>'noticeAction' FROM outbox_event
                WHERE event_type = 'EV-POL-04' AND tenant_id = '001' AND message_key = '001'
                  AND payload->>'tenantId' = '001' AND payload->>'tenantName' = '가람시'
                GROUP BY payload HAVING count(DISTINCT event_id) = 2
                """).query(String.class).list()).containsExactlyInAnyOrder("PUBLISH", "REPLACE", "REMOVE");
    }

    @Test
    @DisplayName("F-POL-07 EV-POL-04 공지 등록·교체·내림은 같은 예약과 올바른 버전으로 한 번씩 요청한다")
    void notices() throws Exception {
        var first = save("start", form(1, 10, 6)).at("/results/0");
        var id = first.path("reservationId").asString();
        var later = form(2, 15, 6).put("action", "REPLACE").put("targetReservationId", id);
        var replacement = save("move", later).at("/results/0");
        save("cancel", cancel(4, id));
        var requests = jdbc.sql(
                        "SELECT payload FROM outbox_event WHERE event_type='EV-POL-04' ORDER BY (payload->>'changeNo')::bigint")
                .query((r, n) -> json.readTree(r.getString(1)))
                .list();
        assertThat(requests)
                .extracting(row -> row.path("noticeAction").asString())
                .containsExactly("PUBLISH", "REPLACE", "REMOVE");
        assertThat(requests)
                .allMatch(row -> row.path("reservationId").asString().equals(id));
        assertThat(requests.getFirst().path("versionId")).isEqualTo(first.path("versionId"));
        assertThat(requests.get(1).path("previousVersionId")).isEqualTo(first.path("versionId"));
        assertThat(requests.get(1).path("versionId")).isEqualTo(replacement.path("versionId"));
        assertThat(requests.getLast().path("versionId")).isEqualTo(replacement.path("versionId"));
        assertThat(requests.getLast().path("removeReason").asString()).isEqualTo("CANCELLED");
        assertThat(requests.getLast().path("summary").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-POL-07 E3 잘못된 식별자와 필수 요금 누락, 분실 전환 범위 밖의 값은 거절한다")
    void invalidRuleAndIds() throws Exception {
        submit(REVIEW, "", cancel(1, "bad")).andExpect(status().isBadRequest());
        submit(SAVE, "base-id", form(1, 10, 2).put("baseVersionId", "bad")).andExpect(status().isBadRequest());
        var missing = form(1, 10, 2);
        rule(missing).remove("unitFee");
        submit(SAVE, "fee", missing).andExpect(status().isBadRequest());
        for (int hours : new int[] {0, 73}) {
            var request = form(1, 10, 2);
            rule(request).put("lossHours", hours);
            submit(SAVE, "loss" + hours, request).andExpect(status().isBadRequest());
        }
        assertThat(events()).isZero();
    }

    private ObjectNode confirm(ObjectNode request, String reservation) {
        return request.putArray("followUps").addObject().put("reservationId", reservation);
    }

    private ObjectNode monthOff(int last, int days, int month) {
        var request = form(last, days, month);
        rule(request).putArray(FIELD).addObject().put("month", month).put("isClosed", true);
        return request;
    }

    @Test
    @DisplayName("F-POL-07 월별 휴무·운영·24시간 전환을 검토하고 사본과 이벤트로 같은 값을 전달한다")
    void closeReopenAndClear() throws Exception {
        var december = monthOff(1, 10, 12);
        submit(REVIEW, "", december)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].rule.monthlyOperatingHours[0].isClosed")
                        .value(true));
        var first = save("closed", december).at("/results/0");
        var id = first.path("reservationId").asString();
        assertThat(payload(2).path(FIELD))
                .isEqualTo(rule(december).path(FIELD))
                .isEqualTo(snapshot.execute("001").at("/plannedVersions/0/monthlyOperatingHours"));
        assertThat(payload(2).at("/products/0/price").asInt()).isEqualTo(1000);
        var open = form(2, 10, 12).put("action", "REPLACE").put("targetReservationId", id);
        save("open", open);
        assertThat(payload(4).path(FIELD)).isEqualTo(rule(open).path(FIELD));
        var again = monthOff(4, 10, 12).put("action", "REPLACE").put("targetReservationId", id);
        save("again", again);
        var clear = form(6, 20, 12).put("body", "12월 24시간 운영");
        rule(clear).putArray(FIELD);
        save("clear", clear);
        assertThat(payload(6).at("/monthlyOperatingHours/0/isClosed").asBoolean())
                .isTrue();
        assertThat(payload(7).path(FIELD).size()).isZero();
        assertThat(snapshot.execute("001").at("/plannedVersions/1/monthlyOperatingHours"))
                .isEqualTo(payload(7).path(FIELD));
    }

    @Test
    @DisplayName("F-POL-07 E3 휴무와 시간 혼용, false, 다른 시간표와 중복 월은 저장할 수 없다")
    void invalidClosedMonth() throws Exception {
        var mix = form(1, 10, 7);
        ((ObjectNode) mix.at("/rule/monthlyOperatingHours/0")).put("isClosed", true);
        submit(SAVE, "mix", mix).andExpect(status().isBadRequest());
        var disabled = monthOff(1, 10, 7);
        ((ObjectNode) disabled.at("/rule/monthlyOperatingHours/0")).put("isClosed", false);
        submit(REVIEW, "", disabled).andExpect(status().isBadRequest());
        var repeated = form(1, 10, 7);
        rule(repeated).withArray(FIELD).addObject().put("month", 7).put("isClosed", true);
        submit(SAVE, "duplicate-month", repeated).andExpect(status().isBadRequest());
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-POL-07 S1 앞 휴무 취소 시 뒤 예약의 원문·요약 확인을 요구하고 수정한 내용으로 교체 공지한다")
    void reviseInheritedText() throws Exception {
        var june =
                save("june", monthOff(1, 10, 6)).at("/results/0/reservationId").asString();
        var july = monthOff(2, 20, 6).put("body", "6월은 휴무, 7월은 06~22시").put("summary", "6월과 7월 변경");
        july.putArray("directChangeMonths").add(7);
        rule(july)
                .withArray(FIELD)
                .addObject()
                .put("month", 7)
                .put("startTime", "06:00")
                .put("endTime", "22:00");
        var prior = save("july", july).at("/results/0");
        var request = cancel(3, june);
        submit(REVIEW, "", request)
                .andExpect(jsonPath("$.data.isSavable").value(false))
                .andExpect(jsonPath("$.data.results[1].needsConfirmation").value(true))
                .andExpect(jsonPath("$.data.results[1].body").value("6월은 휴무, 7월은 06~22시"))
                .andExpect(jsonPath("$.data.results[1].rule.monthlyOperatingHours[0].month")
                        .value(7));
        submit(SAVE, "missing", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_REVIEW_INCOMPLETE"));
        assertThat(events()).isEqualTo(6);
        var follow = confirm(request, prior.path("reservationId").asString())
                .put("body", "7월은 06~22시")
                .put("summary", "7월 변경");
        follow.put("effectiveAt", now.plusDays(2).toString());
        submit(SAVE, "early", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_SCHEDULE_INVALID"));
        follow.remove("effectiveAt");
        var result = save("fix", request).at("/results/1");
        assertThat(result.path("outcome").asString()).isEqualTo("REPLACED");
        assertThat(result.path("previousVersionId")).isEqualTo(prior.path("versionId"));
        assertThat(jdbc.sql("SELECT body FROM document_version WHERE version_id=? AND tenant_id='001'")
                        .param(result.path("versionId").asString())
                        .query(String.class)
                        .single())
                .isEqualTo("7월은 06~22시");
        assertThat(jdbc.sql(
                                "SELECT payload->>'summary' FROM outbox_event WHERE event_type='EV-POL-04' AND payload->>'noticeAction'='REPLACE'")
                        .query(String.class)
                        .single())
                .isEqualTo("7월 변경");
        assertThat(payload(6).path(FIELD).size()).isOne();
        assertThat(payload(6).at("/monthlyOperatingHours/0/month").asInt()).isEqualTo(7);
    }

    private ObjectNode pricing(int last, int days) {
        var request = form(last, days);
        request.putArray("directChangeItems").add("FARE").add("REFUND");
        return request;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("F-POL-07 S1 앞 예약 취소 시 단위 요금·환불 기한은 되돌리고 뒤의 유예시간·부분환불만 유지한다")
    void independentFields(boolean legacy) throws Exception {
        var raise = pricing(1, 10);
        rule(raise).put("unitFee", 300).put("refundDays", 14);
        var first = save("raise", raise).at("/results/0/reservationId").asString();
        var grace = pricing(2, 20);
        rule(grace)
                .put("unitFee", 300)
                .put("refundDays", 14)
                .put("graceMinutes", 10)
                .put("refundType", "PRORATED");
        var second = save("grace", grace).at("/results/0");
        assertThat(second.path("directChangeFields"))
                .isEqualTo(json.createArrayNode().add("graceMinutes").add("refundType"));
        if (legacy)
            jdbc.sql(
                            "UPDATE document_version SET direct_changes=direct_changes-'directChangeFields' WHERE tenant_id='001' AND recorded_status='PLANNED'")
                    .update();
        var request = cancel(3, first);
        confirm(request, second.path("reservationId").asString());
        var result = save("cancel", request).at("/results/1");
        assertThat(result.path("outcome").asString()).isEqualTo("RECALCULATED");
        assertThat(result.path("versionId")).isEqualTo(second.path("versionId"));
        var restored = payload(5);
        assertThat(restored.path("unitFee").asInt()).isEqualTo(200);
        assertThat(restored.path("graceMinutes").asInt()).isEqualTo(10);
        assertThat(restored.path("refundDays").asInt()).isEqualTo(7);
        assertThat(restored.path("refundType").asString()).isEqualTo("PRORATED");
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 원 단위 초과 요금은 올림과 유예·상한 적용 후 정수 저장 범위로 제한한다")
    void feeBounds() throws Exception {
        var request = pricing(1, 10);
        request.putArray("directChangeItems").add("FARE").add("THEFT_HOURS").add("FEE_CAP");
        var r = rule(request)
                .put("chargeUnitMinutes", 1)
                .put("unitFee", 10_000_000)
                .put("graceMinutes", 0);
        submit(REVIEW, "", request)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("FEE_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.data.conflicts[0].reservationId").value(nullValue()))
                .andExpect(jsonPath("$.data.results[0].reservationId").value(nullValue()));
        submit(SAVE, "overflow", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_FEE_OUT_OF_RANGE"));
        r.put("theftHours", Integer.MAX_VALUE).put("unitFee", Integer.MAX_VALUE);
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isSavable").value(false));
        r.put("theftHours", 1).put("chargeUnitMinutes", 59);
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isSavable").value(false));
        r.put("graceMinutes", 60);
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isSavable").value(true));
        r.put("graceMinutes", 0).put("chargeUnitMinutes", 60);
        submit(REVIEW, "", request).andExpect(jsonPath("$.data.isSavable").value(true));
        r.put("chargeUnitMinutes", 1).put("feeCap", 50000);
        save("cap", request);
        assertThat(payload(2).path("feeCap").asInt()).isEqualTo(50000);
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 상한 예약 취소로 뒤의 금액이 범위를 넘으면 두 예약과 사본을 그대로 보존한다")
    void uncappedFollowUp() throws Exception {
        var cap = form(1, 10);
        cap.putArray("directChangeItems").add("FEE_CAP");
        rule(cap).put("feeCap", 10000);
        var first = save("cap", cap).at("/results/0/reservationId").asString();
        var large = pricing(2, 20);
        rule(large).put("unitFee", Integer.MAX_VALUE).put("feeCap", 10000);
        var second = save("high", large).at("/results/0/reservationId").asString();
        var request = cancel(3, first);
        confirm(request, second);
        submit(REVIEW, "", request)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("FEE_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.data.conflicts[0].reservationId").value(second));
        submit(SAVE, "cancel", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_FEE_OUT_OF_RANGE"));
        assertThat(snapshot.execute("001").path("plannedVersions").size()).isEqualTo(2);
        assertThat(events()).isEqualTo(6);
    }

    @Test
    @DisplayName("F-POL-07 S1 변경의 영향을 받지 않는 앞 예약을 후속 예약으로 옮겨 고칠 수 없다")
    void unaffectedCannotBecomeFollowUpByMoving() throws Exception {
        var planned = save("closure", monthOff(1, 10, 6))
                .at("/results/0/reservationId")
                .asString();
        var request = form(2, 20, 6);
        confirm(request, planned).put("effectiveAt", now.plusDays(30).toString());
        submit(REVIEW, "", request)
                .andExpect(jsonPath("$.data.isSavable").value(false))
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("FOLLOW_UP_UNCONFIRMED"));
        submit(SAVE, "move", request)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_REVIEW_INCOMPLETE"));
        assertThat(events()).isEqualTo(3);
        assertThat(snapshot.execute("001")
                        .at("/plannedVersions/0/monthlyOperatingHours/0/isClosed")
                        .asBoolean())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"graceMinutes", "refundType"})
    @DisplayName("F-POL-07 A2 휴무만 추가할 때 기존 예약에서 직접 바꾸지 않은 요금·환불 항목을 함께 바꿀 수 없다")
    void rejectUndeclaredFieldsOnAdd(String field) throws Exception {
        var raise = pricing(1, 10);
        rule(raise).put("unitFee", 300).put("refundDays", 14);
        var target = save("raise", raise).at("/results/0/reservationId").asString();
        var planned = snapshot.execute("001").path("plannedVersions");
        var closure = monthOff(2, 10, 12).put("action", "ADD").put("targetReservationId", target);
        rule(closure).put("unitFee", 300).put("refundDays", 14);
        if (field.equals("graceMinutes")) rule(closure).put(field, 60);
        else rule(closure).put(field, "PRORATED");

        submit(REVIEW, "", closure)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isSavable").value(false))
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("RULE_MISMATCH"))
                .andExpect(jsonPath("$.data.conflicts[0].reservationId").value(target));
        submit(SAVE, "add", closure)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_RULE_MISMATCH"));
        assertThat(snapshot.execute("001").path("plannedVersions")).isEqualTo(planned);
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 A2 휴무를 추가해도 앞 예약과 우연히 같아진 직접 지정 단위 요금을 보존한다")
    void keepSamePriceOnAdd() throws Exception {
        var late = pricing(1, 20);
        rule(late).put("unitFee", 300);
        var target = save("late", late).at("/results/0/reservationId").asString();
        var early = pricing(2, 10);
        rule(early).put("unitFee", 300);
        confirm(early, target);
        var first = save("early", early).at("/results/0/reservationId").asString();
        var closure = monthOff(5, 20, 12).put("action", "ADD").put("targetReservationId", target);
        rule(closure).put("unitFee", 300);
        var added = save("add", closure).at("/results/0");
        assertThat(added.path("directChangeFields"))
                .isEqualTo(json.createArrayNode().add("unitFee"));
        var withdraw = cancel(7, first);
        confirm(withdraw, target);
        var result = save("withdraw", withdraw);
        assertThat(result.at("/results/1/rule/unitFee").asInt()).isEqualTo(300);
        assertThat(snapshot.execute("001").at("/plannedVersions/0/unitFee").asInt())
                .isEqualTo(300);
        assertThat(payload(10).at("/monthlyOperatingHours/0/isClosed").asBoolean())
                .isTrue();
    }

    @Test
    @DisplayName("F-POL-07 S1 E2 기존 예약의 직접 요금이 그대로여도 교체해 재공지할 때 금액을 다시 검증한다")
    void revalidateOldAmount() throws Exception {
        var late = pricing(1, 20);
        rule(late).put("unitFee", 300);
        var target = save("late", late).at("/results/0");
        jdbc.sql("UPDATE operating_rule SET unit_fee=2147483647 WHERE tenant_id='001' AND version_id=?")
                .param(target.path("versionId").asString())
                .update();
        var early = pricing(2, 10);
        rule(early).put("unitFee", 250);
        confirm(early, target.path("reservationId").asString());
        submit(REVIEW, "", early)
                .andExpect(jsonPath("$.data.conflicts[0].conflictType").value("FEE_OUT_OF_RANGE"));
        submit(SAVE, "reject", early)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("POL_FEE_OUT_OF_RANGE"));
        assertThat(events()).isEqualTo(3);
    }

    @Test
    @DisplayName("F-POL-07 저장을 같은 키로 동시에 재시도하면 버전·공지·사본을 중복 생성하지 않는다")
    void retry() {
        var results = ConcurrentCalls.twice(() -> save("retry", form(1, 8, 1)));
        assertThat(results).allMatch(r -> r.error() == null);
        assertThat(results.get(0).value()).isEqualTo(results.get(1).value());
        assertThat(events()).isEqualTo(3);
    }
}
