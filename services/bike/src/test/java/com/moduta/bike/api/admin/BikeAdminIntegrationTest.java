package com.moduta.bike.api.admin;

import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.bike.application.ApplyTenantStatus;
import com.moduta.bike.application.TenantStatusInput;
import com.moduta.bike.application.port.TenantSource;
import com.moduta.bike.domain.BikeError;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-BIK-01·02 관리자 API부터 PostgreSQL 업무·아웃박스까지 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class BikeAdminIntegrationTest {
    private static final String ADMIN = "/admin/bike/bikes";
    private static final String CENTRAL = "/central/bike/bikes";
    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632199";
    private static final String KEY = "0193d4e7-1da0-7fa4-a501-f4c7b1632100";
    private static final String KEY2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String STANDARD = "{\"bikeType\":\"일반\"}";
    private static final String ELECTRIC = "{\"bikeType\":\"전기형\"}";
    private static final String CHANGE = """
            {"bikeType":"전기","expectedBikeType":"STANDARD","changeReason":"현장 차종 확인"}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    ApplyTenantStatus apply;

    @Autowired
    TenantStatusInput statusInput;

    @MockitoBean
    TenantSource tenant;

    @Test
    @DisplayName("F-BIK-01 신규 등록은 지역 식별번호, 최초 버전과 EV-BIK-01을 함께 저장한다")
    void registersAndPublishes() throws Exception {
        when(tenant.status()).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return source("READY", true, 1);
        });
        var bike = body(register(KEY, STANDARD).andExpect(status().isCreated())).path("data");
        assertThat(bike.path("bikeNo").asString()).matches("001-(?!000000)[0-9]{6}");
        assertThat(java.util.UUID.fromString(bike.path("bikeId").asString()).version())
                .isEqualTo(7);
        var details = body(mvc.perform(
                        get(ADMIN + "/{ref}", bike.path("bikeId").asString()).with(local())))
                .path("data");
        assertThat(details.path("bikeType").asString()).isEqualTo("STANDARD");
        assertThat(details.path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(details.path("currentBindingId").isNull()).isTrue();
        assertThat(details.path("blockableBindings").isEmpty()).isTrue();
        assertThat(details.path("replaceableAt").isNull()).isTrue();
        var asset =
                json.readTree(jdbc.sql("SELECT payload::text FROM outbox_event WHERE topic='001.bike.asset-changed'")
                        .query(String.class)
                        .single());
        assertThat(asset.path("bikeNo").asString())
                .isEqualTo(bike.path("bikeNo").asString());
        assertThat(asset.path("bikeVersion").asInt()).isOne();
        for (String key : List.of("currentPublicKey", "previousPublicKey", "previousKeyExpiresAt")) {
            assertThat(asset.path(key).isNull()).isTrue();
        }
        assertThat(asset.path("reasons").isArray()).isTrue();
        assertThat(asset.path("reasons").isEmpty()).isTrue();
        verify(tenant).status();
    }

    @Test
    @DisplayName("F-BIK-01 E1·E4 공통 키 만료와 종류 변경 뒤에도 최초 등록 기준으로 재응답한다")
    void replaysFirstRegistrationAfterExpiry() throws Exception {
        when(tenant.status()).thenReturn(source("ACTIVE", true, 3));
        var first =
                body(register(KEY, STANDARD).andExpect(status().isCreated())).path("data");
        String ref = first.path("bikeId").asString();
        mvc.perform(patch(ADMIN + "/{ref}", ref)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHANGE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true));
        jdbc.sql("UPDATE idempotency_key SET expires_at=now()-interval '1 second'")
                .update();
        var repeated = body(register(KEY, "{\"bikeType\":\" 일반형 \"}").andExpect(status().isCreated()))
                .path("data");
        assertThat(repeated).isEqualTo(first);
        register(KEY, ELECTRIC)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_KEY_CONFLICT"));
        assertThat(count("bike")).isOne();
        assertThat(count("outbox_event")).isOne();
        verify(tenant).status();
    }

    @Test
    @DisplayName("F-BIK-01 E2 지자체가 등록 대기 중이면 번호를 발급하지 않고 최종 거절을 재응답한다")
    void deniesRegistrationBeforeReady() throws Exception {
        long sequence =
                jdbc.sql("SELECT last_value FROM bike_no_seq").query(Long.class).single();
        when(tenant.status()).thenReturn(source("REGISTERED", false, 1));
        register(KEY, STANDARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_REGISTRATION_BLOCKED"));
        register(KEY, STANDARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_REGISTRATION_BLOCKED"));
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
        verify(tenant).status();
        assertThat(jdbc.sql("SELECT last_value FROM bike_no_seq")
                        .query(Long.class)
                        .single())
                .isEqualTo(sequence);
    }

    @Test
    @DisplayName("F-BIK-01 E3 Tenant 실패는 같은 내용으로 재시도할 수 있고 변경 본문은 거절한다")
    void retriesUnavailableSourceWithSameBody() throws Exception {
        when(tenant.status())
                .thenThrow(new BusinessException(BikeError.BIK_TENANT_UNAVAILABLE))
                .thenReturn(source("PAUSED", true, 2));
        register(KEY, STANDARD)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_TENANT_UNAVAILABLE"));
        register(KEY, ELECTRIC)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_KEY_CONFLICT"));
        assertThat(count("bike")).isZero();
        register(KEY, STANDARD).andExpect(status().isCreated());
        assertThat(count("outbox_event")).isOne();
        verify(tenant, times(2)).status();
    }

    @Test
    @DisplayName("F-BIK-01 E3 원본 상태와 등록 판정이 모순이면 저장하지 않는다")
    void rejectsContradictoryTenant() throws Exception {
        when(tenant.status()).thenReturn(source("ACTIVE", false, 3));
        register(KEY, STANDARD)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_TENANT_UNAVAILABLE"));
        assertThat(count("bike")).isZero();
    }

    @Test
    @DisplayName("F-BIK-01 E5 누락·공백·미허용 종류와 요청에 넣을 수 없는 항목을 거절한다")
    void validatesRegistrationShape() throws Exception {
        for (String invalid : List.of("{}", "{\"bikeType\":\" \"}", "{\"bikeType\":\"ROAD\"}", "{\"bikeType\":1}")) {
            register(KEY, invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BIK_INVALID_BIKE_TYPE"));
        }
        register(KEY, "{\"bikeType\":\"일반\",\"bikeNo\":\"001-000999\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIK_INVALID_REQUEST"));
        register("invalid-key", STANDARD).andExpect(status().isBadRequest());
        verifyNoInteractions(tenant);
        assertThat(count("bike")).isZero();
    }

    @Test
    @DisplayName("F-BIK-01 E1 동시 같은 키는 최초 ID·번호와 하나의 아웃박스만 남긴다")
    void concurrentRetryCreatesOnce() throws Exception {
        when(tenant.status()).thenReturn(source("ACTIVE", true, 3));
        try (var threads = Executors.newFixedThreadPool(2)) {
            var start = new CyclicBarrier(2);
            java.util.concurrent.Callable<JsonNode> create = () -> {
                start.await(10, TimeUnit.SECONDS);
                return body(register(KEY, STANDARD).andExpect(status().isCreated()))
                        .path("data");
            };
            var one = threads.submit(create);
            var two = threads.submit(create);
            assertThat(one.get(25, TimeUnit.SECONDS)).isEqualTo(two.get(25, TimeUnit.SECONDS));
        }
        assertThat(count("bike")).isOne();
        assertThat(count("outbox_event")).isOne();
    }

    @Test
    @DisplayName("F-BIK-02 A1·A2 관할 페이지 집계는 중복 사유나 커서의 영향을 받지 않고 중앙은 사유 코드만 본다")
    void listsByReasonWithoutDuplicatingCounts() throws Exception {
        when(tenant.status()).thenReturn(source("ACTIVE", true, 3));
        var a = body(register(KEY, STANDARD).andExpect(status().isCreated())).path("data");
        var b = body(register(KEY2, ELECTRIC).andExpect(status().isCreated())).path("data");
        for (var bike : List.of(a, b)) {
            String id = bike.path("bikeId").asString();
            jdbc.sql("UPDATE bike SET operation_status='INSPECTION' WHERE bike_id=:id")
                    .param("id", id)
                    .update();
            for (String basis : List.of("case-1", "case-2")) {
                jdbc.sql("""
                        INSERT INTO bike_reason(reason_id,bike_id,reason_type,basis_id,last_seq,reason_state,assigned_at)
                        VALUES(:reason,:id,'UNRECOVERED',:basis,1,'ACTIVE',now())
                        """)
                        .param("reason", numbers.next())
                        .param("id", id)
                        .param("basis", basis)
                        .update();
            }
        }
        var first = body(mvc.perform(
                get(ADMIN).with(local()).param("reasonType", "UNRECOVERED").param("size", "1")));
        String cursor = first.path("page").path("nextCursor").asString();
        assertThat(cursor).isNotBlank();
        mvc.perform(get(ADMIN)
                        .with(local())
                        .param("reasonType", "UNRECOVERED")
                        .param("cursor", cursor)
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].bikeNo").value(b.path("bikeNo").asString()))
                .andExpect(jsonPath("$.counts.inspection").value(2))
                .andExpect(jsonPath("$.data[0].reasons.length()").value(2));
        mvc.perform(get(ADMIN).with(local()).param("cursor", cursor).param("size", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIK_INVALID_CURSOR"));
        mvc.perform(get(CENTRAL + "/{ref}", a.path("bikeNo").asString()).with(central()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bikeType").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.reasons.length()").value(1))
                .andExpect(jsonPath("$.data.reasons[0]").value("UNRECOVERED"));
        mvc.perform(get(CENTRAL).with(central()).param("bikeType", "STANDARD")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("F-BIK-02 E1 종류 변경만 이력에 기록하고 같은 값·충돌·불변 필드는 이벤트를 내지 않는다")
    void changesOnlyTypeAndKeepsVersion() throws Exception {
        when(tenant.status()).thenReturn(source("READY", true, 1));
        var data = body(register(KEY, STANDARD).andExpect(status().isCreated())).path("data");
        String ref = data.path("bikeNo").asString();
        mvc.perform(patch(ADMIN + "/{ref}", ref)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHANGE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true));
        mvc.perform(patch(ADMIN + "/{ref}", ref)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHANGE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(false));
        mvc.perform(patch(ADMIN + "/{ref}", ref)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedBikeType\":\"STANDARD\",\"bikeType\":\"일반\",\"changeReason\":\"오래된 화면\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_TYPE_CONFLICT"));
        mvc.perform(patch(ADMIN + "/{ref}", ref)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bikeNo\":\"001-000999\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIK_IMMUTABLE_FIELD"));
        assertThat(count("bike_type_change")).isOne();
        assertThat(jdbc.sql("SELECT bike_version FROM bike").query(Long.class).single())
                .isOne();
        assertThat(count("outbox_event")).isOne();
        verify(tenant).status();
    }

    @Test
    @DisplayName("F-BIK-02 E2 섞인 관리자 역할과 타 지역 대상 및 타 지역 자전거는 조회·수정을 거절한다")
    void rejectsWrongRoleAndRegion() throws Exception {
        mvc.perform(get(ADMIN).with(central())).andExpect(status().isForbidden());
        mvc.perform(get(CENTRAL).with(local())).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN)
                        .with(TrustedRequests.fromGateway().tenant(DAEJEON).user(TENANT_GENERAL, USER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BIK_ACCESS_DENIED"));
        mvc.perform(get(ADMIN + "/002-000123").with(local()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BIK_NOT_FOUND"));
        mvc.perform(patch(ADMIN + "/001-000123")
                        .with(central())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CHANGE))
                .andExpect(status().isForbidden());
        verifyNoInteractions(tenant);
    }

    private JsonNode scheduledSource(String checkedAt, String effectiveAt, boolean allowed) {
        return json.readTree("""
                {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":3,"latestChangeNo":8,
                 "appliedAt":"2026-12-22T09:00:00+09:00","checkedAt":"%s",
                 "flags":{"isAssetRegistrationAllowed":%s},
                 "reservation":{"reservationNo":8,"targetStatus":"ENDED","effectiveAt":"%s",
                 "flags":{"isAssetRegistrationAllowed":false}},"terminationType":null,"endedAt":null}
                """.formatted(checkedAt, allowed, effectiveAt));
    }

    @Test
    @DisplayName("F-BIK-01 종료 예정 직전 원본이 허용한 등록을 Bike 현재 시각으로 거절하지 않는다")
    void trustsSourceDecisionBeforeDeadline() throws Exception {
        when(tenant.status())
                .thenReturn(scheduledSource("2026-12-22T09:59:59.999999999+09:00", "2026-12-22T10:00:00+09:00", true));
        register(KEY, STANDARD).andExpect(status().isCreated());
        assertThat(count("bike")).isOne();
        assertThat(count("outbox_event")).isOne();
        assertThat(count("registration_block")).isZero();
        verify(tenant).status();
    }

    @Test
    @DisplayName("F-BIK-01 E2 원본이 종료 예정 시각에 등록을 불허하면 종료 차단 이력 없이 거절한다")
    void deniesOnlyAtSourceDeadline() throws Exception {
        String deadline = "2100-01-01T09:00:00+09:00";
        when(tenant.status()).thenReturn(scheduledSource(deadline, deadline, false));
        register(KEY, STANDARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_REGISTRATION_BLOCKED"));
        assertThat(count("registration_block")).isZero();
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-BIK-01·10 같은 변경 번호의 예약 누락은 최초 거절로 고정하지 않고 더 최신 취소 확인 후 같은 키로 등록한다")
    void retriesConflictingReservation() throws Exception {
        var before = scheduledSource("2026-12-22T09:59:59+09:00", "2026-12-22T10:00:00+09:00", true);
        apply.execute(statusInput.source(before, "001").update());
        var missing = json.readTree(
                source("ACTIVE", true, 3).toString().replace("\"latestChangeNo\":3", "\"latestChangeNo\":8"));
        var canceled = json.readTree(missing.toString().replace("\"latestChangeNo\":8", "\"latestChangeNo\":9"));
        when(tenant.status()).thenReturn(missing, canceled);
        register(KEY, STANDARD)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_TENANT_UNAVAILABLE"));
        assertThat(count("tenant_snapshot where reservation_no=8 and is_recheck_needed"))
                .isOne();
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
        register(KEY, STANDARD).andExpect(status().isCreated());
        assertThat(
                        count(
                                "tenant_snapshot where latest_change_no=9 and reservation_no is null and not is_recheck_needed"))
                .isOne();
        assertThat(count("outbox_event")).isOne();
        verify(tenant, times(2)).status();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing", "null", "malformed"})
    @DisplayName("F-BIK-01 E3 잘못된 checkedAt은 사본과 번호·이벤트를 건드리지 않고 같은 키 재시도를 허용한다")
    void invalidCheckedAtLeavesStateIntact(String kind) throws Exception {
        apply.execute(statusInput.source(source("READY", true, 1), "001").update());
        var valid = source("ACTIVE", true, 3);
        var bad = (tools.jackson.databind.node.ObjectNode) valid.deepCopy();
        switch (kind) {
            case "missing" -> bad.remove("checkedAt");
            case "null" -> bad.putNull("checkedAt");
            default -> bad.put("checkedAt", "invalid");
        }
        when(tenant.status()).thenReturn(bad, valid);
        register(KEY, STANDARD)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_TENANT_UNAVAILABLE"));
        assertThat(
                        count(
                                "tenant_snapshot where applied_no=1 and latest_change_no=1 and current_status='READY' and not is_recheck_needed"))
                .isOne();
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("registration_block")).isZero();
        register(KEY, STANDARD).andExpect(status().isCreated());
        assertThat(count("bike")).isOne();
        assertThat(count("outbox_event")).isOne();
        verify(tenant, times(2)).status();
    }

    @Test
    @DisplayName("F-BIK-01·10 나노초 원본은 PostgreSQL 왕복 뒤 같은 키 재요청과 다음 등록에서도 일치한다")
    void roundTripsSubmicrosecondSource() throws Exception {
        String instant = "2026-12-23T03:00:00.123456789Z";
        String later = "2026-12-23T03:00:00.123456790Z";
        var original = scheduledSource(instant, later, true);
        var payload = json.readTree(original.toString().replace("2026-12-22T09:00:00+09:00", instant));
        when(tenant.status()).thenReturn(payload);
        var first = body(register(KEY, STANDARD).andExpect(status().isCreated()));
        assertThat(body(register(KEY, STANDARD).andExpect(status().isCreated())))
                .isEqualTo(first);
        register(KEY2, ELECTRIC).andExpect(status().isCreated());
        assertThat(jdbc.sql("""
                select applied_at = ?::timestamptz and scheduled_at = ?::timestamptz and not is_recheck_needed
                from tenant_snapshot
                """).params(instant, later).query(Boolean.class).single())
                .isTrue();
        assertThat(count("bike")).isEqualTo(2);
        verify(tenant, times(2)).status();
    }

    @Test
    @DisplayName("F-BIK-01 E2 미등록 지자체는 등록 불허만 확정하고 종료 이력을 만들지 않는다")
    void replayMissingTenantRejection() throws Exception {
        when(tenant.status()).thenThrow(new BusinessException(BikeError.BIK_REGISTRATION_BLOCKED));
        for (int i = 0; i < 2; i++)
            register(KEY, STANDARD)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("BIK_REGISTRATION_BLOCKED"));
        verify(tenant).status();
        assertThat(count("registration_block")).isZero();
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private ResultActions register(String key, String body) throws Exception {
        return mvc.perform(post(ADMIN)
                .with(local())
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private JsonNode body(ResultActions action) throws Exception {
        return json.readTree(action.andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode source(String status, boolean allowed, long number) {
        return json.readTree("""
                {"tenantId":"001","operationStatus":"%s","appliedNo":%d,"latestChangeNo":%d,
                 "appliedAt":"2026-12-22T09:00:00+09:00","checkedAt":"2026-12-23T12:00:00+09:00","reservation":null,
                 "flags":{"isAssetRegistrationAllowed":%b},"terminationType":null,"endedAt":null}
                """.formatted(status, number, number, allowed));
    }

    private static TrustedRequests local() {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(TENANT_GENERAL, USER)
                .userTenant(SEOUL);
    }

    private static TrustedRequests central() {
        return TrustedRequests.fromGateway().tenant(SEOUL).user(CENTRAL_MASTER, USER);
    }

    @Test
    @DisplayName("F-BIK-01 E2 Tenant 허용 응답을 받는 동안 확정 종료가 먼저 저장되면 신규 등록을 막는다")
    void honorsTerminationThatCommitsWhileRegistrationIsCheckingSource() throws Exception {
        var ended = json.readTree("""
                {"tenantId":"001","operationStatus":"ENDED","appliedNo":7,"latestChangeNo":7,"checkedAt":"2026-12-23T12:00:00+09:00",
                 "appliedAt":"2026-12-22T12:00:00+09:00","endedAt":"2026-12-22T12:00:00+09:00",
                 "terminationType":"NORMAL","reservation":null,"flags":{"isAssetRegistrationAllowed":false}}
                """);
        when(tenant.status()).thenAnswer(call -> {
            apply.execute(statusInput.source(ended, "001").update());
            return source("ACTIVE", true, 3);
        });
        register(KEY, STANDARD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_REGISTRATION_BLOCKED"));
        assertThat(count("bike")).isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("registration_block")).isOne();
    }

    private ResultActions registerCenter(String payload) throws Exception {
        return mvc.perform(post("/admin/bike/maintenance-centers")
                .with(local())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload));
    }

    @Test
    @DisplayName("F-BIK-05 E1 공통 키 만료 뒤 다른 본문을 거절해도 최초 등록은 그대로 재응답한다")
    void centerConflictAfterExpiry() throws Exception {
        String original = """
                {"centerName":"서울","address":"역 앞","latitude":37.5,"longitude":127}
                """;
        var first = body(registerCenter(original).andExpect(status().isCreated()));
        jdbc.sql("UPDATE idempotency_key SET expires_at=now()-interval '1 second'")
                .update();
        registerCenter(original.replace("서울", "대전"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_KEY_CONFLICT"));
        assertThat(body(registerCenter(original).andExpect(status().isCreated())))
                .isEqualTo(first);
        assertThat(count("maintenance_center")).isOne();
        assertThat(count("center_change")).isOne();
        assertThat(count("outbox_event")).isOne();
    }

    @Test
    @DisplayName("F-BIK-05 정비센터 변경 뒤 최초 접수 재응답과 버전 충돌")
    void centerReplay() throws Exception {
        String path = "/admin/bike/maintenance-centers";
        String payload = """
 {"centerName":"서울","address":"역 앞","latitude":37.5,"longitude":127}
 """;
        var first = body(mvc.perform(post(path)
                        .with(local())
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated()));
        String target = path + "/" + first.path("data").path("centerId").asString();
        assertThat(jdbc.sql("""
select registration_hash=encode(sha256(convert_to('["001","API-BIK-11","서울","역 앞","37.5000000","127.0000000"]','UTF8')),'hex') from center_change
""").query(Boolean.class).single()).isTrue();
        mvc.perform(patch(target)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
{"expectedCenterVersion":1,"changeReason":"확인","useStatus":"ENABLED"}
"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.centerVersion").value(1));
        assertThat(count("center_change")).isOne();
        assertThat(count("outbox_event")).isOne();
        mvc.perform(patch(target)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
{"expectedCenterVersion":1,"centerId":"other","changeReason":"수리","useStatus":"DISABLED"}
"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_CENTER_CONFLICT"));
        String change = """
 {"expectedCenterVersion":1,"changeReason":"수리","useStatus":"DISABLED"}
 """;
        mvc.perform(patch(target)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(change))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.centerVersion").value(2));
        mvc.perform(patch(target)
                        .with(local())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(change))
                .andExpect(status().isConflict());
        assertThat(body(mvc.perform(post(path)
                                .with(local())
                                .header("Idempotency-Key", KEY)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                        .andExpect(status().isCreated())))
                .isEqualTo(first);
    }

    @Autowired
    com.moduta.bike.infra.event.CenterIntakeListener intakes;

    @Test
    @DisplayName("F-BIK-09 타 지역 경보 뒤에도 같은 입고 ID의 지역 내 작업과 충돌 경보를 각각 한 번만 생성")
    void intakeOnce() throws Exception {
        when(tenant.status()).thenReturn(source("READY", true, 1));
        String no = body(register(KEY, STANDARD).andExpect(status().isCreated()))
                .path("data")
                .path("bikeNo")
                .asString();
        jdbc.sql(
                        "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,'센터','서울',37,127)")
                .param(KEY2)
                .update();
        var time = java.time.OffsetDateTime.parse("2026-12-28T01:00:00Z");
        var foreign = new com.moduta.common.event.EventEnvelope(
                numbers.nextUuid(),
                "EV-FOP-02",
                1,
                time,
                "002",
                json.createObjectNode().put("intakeId", KEY).put("tenantId", "002"));
        intakes.handle(foreign);
        intakes.handle(foreign);
        assertThat(count("repair_task")).isZero();
        assertThat(count("ops_alert")).isOne();
        for (int i : List.of(0, 0, 1, 1)) {
            var payload = json.createObjectNode()
                    .put("intakeId", KEY)
                    .put("bikeNo", no)
                    .put("tenantId", "001")
                    .put("centerId", KEY2)
                    .put("completedAt", time.plusHours(i).toString());
            intakes.handle(new com.moduta.common.event.EventEnvelope(
                    numbers.nextUuid(), "EV-FOP-02", 1, time, "001", payload));
        }
        assertThat(jdbc.sql("select count(*) from repair_task where task_status='READY'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("""
                select a.source_key from ops_alert a join outbox_event o on o.event_id=a.outbox_event_id
                where a.alert_type='BAD_INTAKE' and o.event_type='EV-COM-01'
                """).query(String.class).list()).containsExactlyInAnyOrder("FOREIGN:" + KEY, KEY);
    }

    @Test
    @DisplayName("F-BIK-05 A2 빈 센터 목록과 상태 조건, 다음 쪽 조회")
    void centerPages() throws Exception {
        String url = "/admin/bike/maintenance-centers";
        mvc.perform(get(url).with(local()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        for (String name : List.of("A", "B")) {
            jdbc.sql(
                            "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,'서울',37,127)")
                    .params(numbers.nextUuid().toString(), name)
                    .update();
        }
        mvc.perform(get(url).with(local()).param("useStatus", "DISABLED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        var first = body(
                mvc.perform(get(url).with(local()).param("useStatus", "ENABLED").param("size", "1"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data[0].centerName").value("A")));
        mvc.perform(get(url).with(local())
                        .param("useStatus", "ENABLED")
                        .param("size", "1")
                        .param("cursor", first.path("page").path("nextCursor").asString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].centerName").value("B"))
                .andExpect(jsonPath("$.page.nextCursor").isEmpty());
    }

    @Test
    @DisplayName("F-BIK-09 다른 지자체 입고는 한국 시각 경보만 남긴다")
    void foreignIntake() {
        var time = java.time.OffsetDateTime.parse("2026-12-28T01:00:00Z");
        intakes.handle(new com.moduta.common.event.EventEnvelope(
                numbers.nextUuid(),
                "EV-FOP-02",
                1,
                time,
                "002",
                json.createObjectNode().put("intakeId", KEY).put("tenantId", "002")));
        assertThat(count("repair_task")).isZero();
        assertThat(count("ops_alert")).isOne();
        assertThat(jdbc.sql("select source_key from ops_alert")
                        .query(String.class)
                        .single())
                .isEqualTo("FOREIGN:" + KEY);
        assertThat(jdbc.sql("select payload->>'businessId' from outbox_event where event_type='EV-COM-01'")
                        .query(String.class)
                        .single())
                .isEqualTo(KEY);
        assertThat(jdbc.sql(
                                "select right(payload->>'occurredAt',6)='+09:00' and right(payload->>'validUntil',6)='+09:00' from outbox_event where event_type='EV-COM-01'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-BIK-09 운영 종료 뒤 도착한 입고는 증빙을 마감한다")
    void closedIntake() throws Exception {
        when(tenant.status()).thenReturn(source("READY", true, 1));
        String no = body(register(KEY, STANDARD).andExpect(status().isCreated()))
                .path("data")
                .path("bikeNo")
                .asString();
        jdbc.sql(
                        "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,'센터','서울',37,127)")
                .param(KEY2)
                .update();
        var time = java.time.OffsetDateTime.parse("2026-12-28T01:00:00Z");

        jdbc.sql(
                        "insert into registration_block(singleton_id,end_applied_no,ended_at,blocked_at) values(1,7,now(),now())")
                .update();
        var payload = json.createObjectNode()
                .put("intakeId", KEY)
                .put("bikeNo", no)
                .put("tenantId", "001")
                .put("centerId", KEY2)
                .put("completedAt", time.toString());
        intakes.handle(
                new com.moduta.common.event.EventEnvelope(numbers.nextUuid(), "EV-FOP-02", 1, time, "001", payload));
        assertThat(jdbc.sql("select evidence_closed_at is not null and handover_ref=intake_id from repair_task")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @DisplayName("F-BIK-09 형식 오류 입고 번호는 경보와 발행 본문에서 제외하고 원본 이벤트별 한 번만 기록한다")
    void invalidIntakeIdUsesEventId() {
        var time = java.time.OffsetDateTime.parse("2026-12-28T01:00:00Z");
        for (String invalid : List.of("invalid-input", KEY.replace("-7fa4-", "-4fa4-"), "", "x".repeat(41))) {
            var eventId = numbers.nextUuid();
            var payload = json.createObjectNode()
                    .put("intakeId", invalid)
                    .put("tenantId", "001")
                    .put("centerId", KEY2);
            var event = new com.moduta.common.event.EventEnvelope(eventId, "EV-FOP-02", 1, time, "001", payload);
            intakes.handle(event);
            intakes.handle(event);
            String persisted =
                    jdbc.sql("""
                    select o.payload::text from ops_alert a join outbox_event o on o.event_id=a.outbox_event_id
                    where a.source_key=? and o.event_type='EV-COM-01'
                    """).param(eventId.toString()).query(String.class).single();
            assertThat(json.readTree(persisted).path("businessId").asString()).isEqualTo(eventId.toString());
            if (!invalid.isEmpty()) assertThat(persisted).doesNotContain(invalid);
        }
        assertThat(count("repair_task")).isZero();
        assertThat(count("ops_alert")).isEqualTo(4);
        assertThat(count("outbox_event")).isEqualTo(4);
    }
}
