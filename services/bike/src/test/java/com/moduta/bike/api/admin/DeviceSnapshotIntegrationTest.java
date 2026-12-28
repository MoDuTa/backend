package com.moduta.bike.api.admin;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.bike.application.BindBikeDevice;
import com.moduta.bike.application.ExpireBikeKeyBatch;
import com.moduta.bike.application.ExpireBikeKeys;
import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class DeviceSnapshotIntegrationTest {
    @MockitoSpyBean
    BikeAssetEvents assetEvents;

    @MockitoSpyBean
    BikeSnapshots snapshots;

    @Test
    @DisplayName("F-BIK-03 E3 교체 이벤트 저장이 실패하면 이전 연결과 버전이 유지되고 같은 요청으로 복구한다")
    void rollback() throws Exception {
        var old = first();
        var request = replace(old, 2, "LOST");
        String key = id();
        doThrow(new DataAccessResourceFailureException("발행 기록 저장 실패"))
                .doCallRealMethod()
                .when(assetEvents)
                .changed(eq(A), any(OffsetDateTime.class));
        assertThatThrownBy(() -> devices.execute(
                        IdempotencyKey.of(key, RequestActor.user(USER), SEOUL, Map.of("bikeNo", A)),
                        new DeviceBindings.Change(A, "D2", material(2), "LOST", "현장 장치 교체", old),
                        true))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(current()).isEqualTo(old);
        assertThat(events()).isOne();
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(2);
        send(A, key, request).andExpect(status().isOk());
        assertThat(events()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIK-03 A1 다른 자전거에서 만료한 키를 정리 주기 전에 재사용하면 양쪽 사본이 갱신된다")
    void expiredTransfer() throws Exception {
        var old = first();
        send(A, id(), replace(old, 2, "REPLACE")).andExpect(status().isOk());
        age();
        send(B, id(), initial(1)).andExpect(status().isOk());
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(4);
        assertThat(events()).isEqualTo(4);
        assertThat(bindings.expiredBikes(databaseTime.now().atOffset(ZoneOffset.UTC)))
                .isEmpty();
    }

    @Test
    @DisplayName("F-BIK-03 A1 보류만 만료한 경우 별도 발행 없이 지문이 해제된다")
    void heldExpiry() throws Exception {
        var held = insertExpiredHeld();
        batch.execute();
        assertThat(jdbc.sql("SELECT key_state FROM device_binding WHERE binding_id=?")
                        .param(held)
                        .query(String.class)
                        .single())
                .isEqualTo("RETIRED");
        assertThat(events()).isZero();
        assertThat(asset().path("bikeVersion").asInt()).isOne();
        send(B, id(), initial(1)).andExpect(status().isOk());
    }

    private String insertExpiredHeld() {
        var held = id();
        jdbc.sql("""
            INSERT INTO device_binding(binding_id,bike_id,key_fingerprint,key_state,bound_at,unbound_at,expires_at,revoked_at,revocation_reason,change_kind)
            SELECT ?,bike_id,encode(sha256(decode(?,'base64')),'hex'),'HELD',now()-interval '26 hours',
                now()-interval '25 hours',now()-interval '1 hour',now()-interval '24 hours','PREV_LOST','INITIAL'
            FROM bike WHERE bike_no=?
            """).params(held, material(1), A).update();
        return held;
    }

    @Test
    @DisplayName("F-BIK-03 A2 잠금 뒤 만료 직전에 판정한 보류 키 사고는 저장 중 만료돼도 차단한다")
    void incidentTimeSurvivesExpiry() throws Exception {
        String held = insertExpiredHeld();
        var deadline = jdbc.sql("SELECT expires_at FROM device_binding WHERE binding_id=?")
                .param(held)
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
        // 실제 DB 시각은 이미 만료 후다. 잠금 뒤 판정 시각만 경계로 옮긴다.
        var before = deadline.minusNanos(1000);
        doReturn(deadline).when(databaseTime).now();
        conflict(send(A, id(), incident(held)), "BIK_BINDING_CONFLICT");
        doReturn(before).when(databaseTime).now();
        send(A, id(), incident(held)).andExpect(status().isOk());
        assertThat(jdbc.sql(
                                "SELECT incident_at FROM device_binding WHERE binding_id=? AND key_state='RETIRED' AND revocation_reason='PREV_LOST'")
                        .param(held)
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(before);
        doReturn(deadline.plusSeconds(1)).when(databaseTime).now();
        batch.execute();
        conflict(send(B, id(), initial(1)), "BIK_KEY_REVOKED");
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-BIK-03 E3 만료 발행 실패는 해당 자전거만 롤백하고 다음 회차에 다시 처리한다")
    void expiryIsolatesFailedBike() throws Exception {
        var old = first();
        send(A, id(), replace(old, 2, "REPLACE")).andExpect(status().isOk());
        send(B, id(), initial(3)).andExpect(status().isOk());
        var other = jdbc.sql(
                        "SELECT binding_id FROM device_binding JOIN bike USING(bike_id) WHERE bike_no=? AND key_state='CURRENT'")
                .param(B)
                .query(String.class)
                .single();
        send(B, id(), replace(other, 4, "REPLACE")).andExpect(status().isOk());
        age();
        doThrow(new DataAccessResourceFailureException("발행 기록 저장 실패"))
                .doCallRealMethod()
                .when(assetEvents)
                .changed(eq(A), any(OffsetDateTime.class));
        batch.execute();
        assertThat(bindings.expiredBikes(databaseTime.now().atOffset(ZoneOffset.UTC)))
                .containsExactly(A);
        assertThat(events()).isEqualTo(5);
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(3);
        batch.execute();
        assertThat(bindings.expiredBikes(databaseTime.now().atOffset(ZoneOffset.UTC)))
                .isEmpty();
        assertThat(events()).isEqualTo(6);
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(4);
    }

    @Test
    @DisplayName("F-BIK-08 E1 조회 장애를 빈 사본과 구별한다")
    void unavailable() throws Exception {
        doThrow(new DataAccessResourceFailureException("조회 실패")).when(snapshots).versions("", 5001);
        mvc.perform(get(VERSIONS).with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_SNAPSHOT_UNAVAILABLE"));
    }

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632199";
    private static final String ADMIN = "/admin/bike/bikes/";
    private static final String ROOT = "/internal/bike/";
    private static final String VERSIONS = ROOT + "bikes/versions";
    private static final String SNAPSHOTS = ROOT + "bikes/snapshots";
    private static final String CENTERS = ROOT + "maintenance-centers/";
    private static final String A = "001-000002";
    private static final String B = "001-000005";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    BindBikeDevice devices;

    @Autowired
    ExpireBikeKeys expire;

    @Autowired
    DeviceBindings bindings;

    @Autowired
    ExpireBikeKeyBatch batch;

    @MockitoBean
    DatabaseTime databaseTime;

    @BeforeEach
    void seed() {
        when(databaseTime.now())
                .thenAnswer(call -> jdbc.sql("SELECT clock_timestamp()")
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant());
        for (String no : List.of(A, B)) {
            jdbc.sql("INSERT INTO bike(bike_id,bike_no,bike_type) VALUES(?,?,'STANDARD')")
                    .params(id(), no)
                    .update();
        }
    }

    private String id() {
        return numbers.nextUuid().toString();
    }

    private static String material(int num) {
        var bytes = new byte[32];
        Arrays.fill(bytes, (byte) num);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private ObjectNode initial(int num) {
        return json.createObjectNode()
                .put("deviceId", "D" + num)
                .put("devicePublicKey", material(num))
                .put("changeKind", "INITIAL")
                .put("configured", true);
    }

    private ObjectNode replace(String current, int num, String kind) {
        return initial(num)
                .put("changeKind", kind)
                .put("expectedBindingId", current)
                .put("changeReason", "현장 장치 교체");
    }

    private ObjectNode incident(String current) {
        return json.createObjectNode().put("bindingId", current).put("incidentKind", "LOST");
    }

    private ResultActions send(String no, String key, ObjectNode request) throws Exception {
        return mvc.perform(post(ADMIN + no + (request.has("incidentKind") ? "/device-blocks" : "/device-bindings"))
                .with(TrustedRequests.fromGateway()
                        .tenant(SEOUL)
                        .user(TENANT_GENERAL, USER)
                        .userTenant(SEOUL))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(request)));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .path("data");
    }

    private String current() {
        return jdbc.sql(
                        "SELECT binding_id FROM device_binding JOIN bike USING(bike_id) WHERE bike_no=? AND key_state='CURRENT'")
                .param(A)
                .query(String.class)
                .single();
    }

    private String first() throws Exception {
        send(A, id(), initial(1)).andExpect(status().isOk());
        return current();
    }

    private int events() {
        return jdbc.sql("SELECT count(*) FROM outbox_event")
                .query(Integer.class)
                .single();
    }

    private JsonNode asset() throws Exception {
        return data(mvc.perform(get(SNAPSHOTS).param("bikeNos", A).with(fromService(RENTAL_REGIONAL, SEOUL))))
                .path(0);
    }

    private static void conflict(ResultActions result, String code) throws Exception {
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));
    }

    @Test
    @DisplayName("F-BIK-03 기본·E2·E5 설정 실패 뒤 같은 업무만 재시도하고 최초 성공 결과와 발행 한 건을 보존한다")
    void retry() throws Exception {
        var key = id();
        conflict(send(A, key, initial(1).put("configured", false)), "BIK_SETUP_FAILED");
        assertThat(events()).isZero();
        conflict(send(A, key, initial(2)), "BIK_KEY_CONFLICT");
        var saved = data(send(A, key, initial(1)));
        assertThat(saved.path("status").asString()).isEqualTo("SAVED");
        assertThat(saved.path("previousKeyExpiresAt").isNull()).isTrue();
        assertThat(data(send(A, key, initial(1).put("configured", false)))).isEqualTo(saved);
        conflict(send(B, key, initial(1)), "BIK_KEY_CONFLICT");
        assertThat(events()).isOne();
        assertThat(jdbc.sql("SELECT bound_by FROM device_binding")
                        .query(String.class)
                        .single())
                .isEqualTo(USER);
        var payload = json.readTree(jdbc.sql("SELECT payload::text FROM outbox_event")
                .query(String.class)
                .single());
        assertThat(payload).isEqualTo(asset());
        assertThat(payload.path("bikeVersion").asLong()).isEqualTo(2);
        assertThat(payload.path("currentPublicKey").asString()).isEqualTo(material(1));
        assertThat(payload.has("boundBy")).isFalse();
    }

    @Test
    @DisplayName("F-BIK-03 A1·E1·E4 일반 교체의 24시간 고정, 이전 키 만료와 반복 정리")
    void expiry() throws Exception {
        String old = first();
        var saved = data(send(A, id(), replace(old, 2, "REPLACE")));
        var expires = OffsetDateTime.parse(saved.path("previousKeyExpiresAt").asString());
        assertThat(expires.getOffset().getTotalSeconds()).isEqualTo(9 * 3600);
        assertThat(saved.path("replaceableAt")).isEqualTo(saved.path("previousKeyExpiresAt"));
        assertThat(asset().path("previousPublicKey").asString()).isEqualTo(material(1));
        assertThat(jdbc.sql(
                                "SELECT expires_at=unbound_at+interval '24 hours' FROM device_binding WHERE key_state='PREVIOUS'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        var key = id();
        var request = replace(current(), 3, "REPLACE");
        var denial = send(A, key, request);
        conflict(denial, "BIK_PREVIOUS_KEY_ACTIVE");
        assertThat(json.readTree(denial.andReturn().getResponse().getContentAsByteArray())
                        .path("message")
                        .asString())
                .isEqualTo(expires + "부터 일반 교체가 가능합니다.");
        conflict(send(B, id(), initial(1)), "BIK_BINDING_CONFLICT");
        age();
        assertThat(asset().path("previousPublicKey").isNull()).isTrue();
        conflict(send(A, id(), incident(old)), "BIK_BINDING_CONFLICT");
        bindings.expiredBikes(databaseTime.now().atOffset(ZoneOffset.UTC)).forEach(expire::execute);
        expire.execute(A);
        assertThat(events()).isEqualTo(3);
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(4);
        conflict(send(A, key, request), "BIK_PREVIOUS_KEY_ACTIVE");
        send(A, id(), request).andExpect(status().isOk());
        send(B, id(), initial(1)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-BIK-03 만료 정각에 재교체하면 뒤늦은 정리가 새 이전 키를 지우거나 과거 사본을 발행하지 않는다")
    void replaceAtExpiryBeforeCleanup() throws Exception {
        var monday = OffsetDateTime.parse("2026-12-21T09:03:00+09:00");
        doReturn(monday.minusHours(1).toInstant()).when(databaseTime).now();
        var original = first();
        doReturn(monday.toInstant()).when(databaseTime).now();
        var saved = data(send(A, id(), replace(original, 2, "REPLACE")));
        var deadline = OffsetDateTime.parse(saved.path("previousKeyExpiresAt").asString());
        assertThat(deadline).isEqualTo(monday.plusDays(1));

        doReturn(deadline.toInstant()).when(databaseTime).now();
        assertThat(bindings.expiredBikes(deadline)).containsExactly(A);
        send(A, id(), replace(current(), 3, "REPLACE")).andExpect(status().isOk());
        var latest = asset();
        assertThat(latest.path("currentPublicKey").asString()).isEqualTo(material(3));
        assertThat(latest.path("previousPublicKey").asString()).isEqualTo(material(2));
        assertThat(latest.path("bikeVersion").asInt()).isEqualTo(4);
        assertThat(events()).isEqualTo(3);

        doReturn(deadline.plusMinutes(7).toInstant()).when(databaseTime).now();
        batch.execute();
        // 재교체 전에 대상을 조회한 작업이 늦게 실행되는 경우도 확인한다.
        expire.execute(A);
        assertThat(asset()).isEqualTo(latest);
        assertThat(events()).isEqualTo(3);
    }

    private void age() {
        jdbc.sql("""
            UPDATE device_binding SET bound_at=bound_at-interval '25 hours',unbound_at=unbound_at-interval '25 hours',
              expires_at=expires_at-interval '25 hours' WHERE key_state='PREVIOUS'
            """).update();
    }

    @Test
    @DisplayName("F-BIK-03 A2 현재 단독 차단, 공통 키 만료 후 복구, 재연결과 보류 키 영구 차단")
    void blockAndRebind() throws Exception {
        var old = first();
        send(A, id(), replace(old, 2, "REPLACE")).andExpect(status().isOk());
        var key = id();
        var target = current();
        var blocked = data(send(A, key, incident(target)));
        assertThat(asset().path("currentPublicKey").isNull()).isTrue();
        assertThat(asset().path("previousPublicKey").isNull()).isTrue();
        assertThat(events()).isEqualTo(3);
        conflict(send(B, id(), initial(2).put("deviceId", "other")), "BIK_KEY_REVOKED");
        conflict(send(B, id(), initial(1)), "BIK_BINDING_CONFLICT");
        send(A, id(), initial(3)).andExpect(status().isOk());
        jdbc.sql("UPDATE idempotency_key SET expires_at=now()-interval '1 second'")
                .update();
        assertThat(data(send(A, key, incident(target)))).isEqualTo(blocked);
        conflict(send(A, id(), incident(target)), "BIK_BINDING_CONFLICT");
        conflict(send(A, key, incident(old)), "BIK_KEY_CONFLICT");
        send(A, id(), incident(old).put("incidentKind", "STOLEN")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT revocation_reason FROM device_binding WHERE binding_id=?")
                        .param(old)
                        .query(String.class)
                        .single())
                .isEqualTo("PREV_LOST");
        conflict(send(B, id(), initial(1)), "BIK_KEY_REVOKED");
        assertThat(events()).isEqualTo(4);
        assertThat(asset().path("bikeVersion").asInt()).isEqualTo(5);
    }

    @Test
    @DisplayName("F-BIK-03 A1 사고 교체는 두 키를 즉시 제외하고 사고 키를 영구 차단한다")
    void stolen() throws Exception {
        var old = first();
        send(A, id(), replace(old, 2, "REPLACE")).andExpect(status().isOk());
        var result = data(send(A, id(), replace(current(), 3, "STOLEN")));
        assertThat(result.path("previousKeyExpiresAt").isNull()).isTrue();
        var currentAsset = asset();
        assertThat(currentAsset.path("currentPublicKey").asString()).isEqualTo(material(3));
        assertThat(currentAsset.path("previousPublicKey").isNull()).isTrue();
        conflict(send(B, id(), initial(2)), "BIK_KEY_REVOKED");
        conflict(send(B, id(), initial(1)), "BIK_BINDING_CONFLICT");
        assertThat(jdbc.sql(
                                "SELECT count(*) FROM device_binding WHERE revoked_at IS NOT NULL AND public_key IS NULL AND incident_at IS NULL")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIK-03 A2 직전 단말 차단은 현재 키를 유지하고 다른 자전거의 요청은 거절한다")
    void previous() throws Exception {
        var old = first();
        send(A, id(), replace(old, 2, "REPLACE")).andExpect(status().isOk());
        conflict(send(B, id(), incident(old)), "BIK_BINDING_CONFLICT");
        send(A, id(), incident(old)).andExpect(status().isOk());
        assertThat(asset().path("currentPublicKey").asString()).isEqualTo(material(2));
        assertThat(asset().path("previousPublicKey").isNull()).isTrue();
        conflict(send(B, id(), initial(1)), "BIK_KEY_REVOKED");
        assertThat(events()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"same", "device", "key", "stale"})
    @DisplayName("F-BIK-03 E1·E5 동시 요청은 같은 작업만 재응답하고 한 번만 발행한다")
    void concurrent(String kind) throws Exception {
        boolean stale = kind.equals("stale");
        String current = stale ? first() : id();
        var k = id();
        var secondKey = kind.equals("same") ? k : id();
        var one = stale ? replace(current, 2, "REPLACE") : initial(1);
        var two = switch (kind) {
            case "stale" -> replace(current, 3, "REPLACE");
            case "device" -> initial(2).put("deviceId", "D1");
            case "key" -> initial(1).put("deviceId", "D2");
            default -> initial(1);
        };
        var other = stale || kind.equals("same") ? A : B;
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var x = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return send(A, k, one).andReturn().getResponse().getStatus();
            });
            var y = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return send(other, secondKey, two).andReturn().getResponse().getStatus();
            });
            assertThat(List.of(x.get(15, TimeUnit.SECONDS), y.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, kind.equals("same") ? 200 : 409);
        }
        assertThat(events()).isEqualTo(stale ? 2 : 1);
    }

    @Test
    @DisplayName("F-BIK-03 입력 오류와 권한·지역 불일치 차단")
    void invalid() throws Exception {
        for (var body : List.of(
                initial(1).put("boundBy", USER),
                initial(1).put("deviceId", "bad id"),
                initial(1).put("configured", "true"),
                initial(1).put("devicePublicKey", "bad"),
                initial(1).put("changeKind", "REPLACE"),
                replace(id(), 1, "REPLACE").put("changeReason", " "),
                incident(id()).put("incidentKind", "REPLACE"),
                incident(id()).put("configured", true))) {
            send(A, id(), body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BIK_INVALID_REQUEST"));
        }
        send("002-000001", id(), initial(1)).andExpect(status().isNotFound());
        send("001-000099", id(), initial(1)).andExpect(status().isNotFound());
        mvc.perform(post(ADMIN + A + "/device-bindings")
                        .with(TrustedRequests.fromGateway().tenant(SEOUL).user(CENTRAL_MASTER, USER))
                        .header("Idempotency-Key", id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(initial(1))))
                .andExpect(status().isForbidden());
        assertThat(events()).isZero();
    }

    @Test
    @DisplayName("F-BIK-08 기본 번호순 페이지와 요청 순서, 해제된 사유 및 연결 전 빈 키")
    void orderedBikes() throws Exception {
        jdbc.sql("""
            INSERT INTO bike_reason(reason_id,bike_id,reason_type,basis_id,last_seq,reason_state)
            SELECT ?,bike_id,'UNRECOVERED','case-1',7,'RELEASED_FIRST' FROM bike WHERE bike_no=?
            """).params(id(), A).update();
        mvc.perform(get(VERSIONS).param("size", "1").with(fromService(SIMULATOR).tenant(SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.nextCursor").value(A))
                .andExpect(jsonPath("$.data[0].bikeVersion").value(1));
        mvc.perform(get(VERSIONS).param("cursor", A).with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(5000))
                .andExpect(jsonPath("$.page.nextCursor").isEmpty())
                .andExpect(jsonPath("$.data[0].bikeNo").value(B));
        var rows = data(mvc.perform(get(SNAPSHOTS)
                        .param("bikeNos", B + ",002-000001,001-000004," + A)
                        .with(fromService(SIMULATOR).tenant(SEOUL)))
                .andExpect(jsonPath("$.page.size").value(2)));
        assertThat(rows.path(0).path("bikeNo").asString()).isEqualTo(B);
        assertThat(rows.path(1).path("bikeNo").asString()).isEqualTo(A);
        assertThat(rows.path(1).path("currentPublicKey").isNull()).isTrue();
        var reason = rows.path(1).path("reasons").path(0);
        assertThat(reason.path("appliedSeq").asLong()).isEqualTo(7);
        assertThat(reason.path("active").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("F-BIK-08 E2 지역 필터 전 상한, 잘못된 커서와 다른 서비스 차단")
    void scope() throws Exception {
        mvc.perform(get(VERSIONS).param("cursor", "002-000001").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIK_INVALID_CURSOR"));
        mvc.perform(get(VERSIONS).param("size", "5001").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(SNAPSHOTS)
                        .param("bikeNos", String.join(",", Collections.nCopies(501, "002-000001")))
                        .with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIK_TOO_MANY_BIKES"));
        mvc.perform(get(SNAPSHOTS).param("bikeNos", A + ",").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(VERSIONS).with(fromService(FIELD_OPS, SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BIK_ACCESS_DENIED"));
        mvc.perform(get(VERSIONS).with(fromService(RENTAL_REGIONAL, DAEJEON))).andExpect(status().isForbidden());
        mvc.perform(get(VERSIONS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BIK_INTERNAL_AUTH_REQUIRED"));
        mvc.perform(get(CENTERS + "versions").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("F-BIK-08 Field Ops만 중지 센터를 포함해 요청 순서로 대조한다")
    void centers() throws Exception {
        var first = id();
        var second = id();
        for (var center : List.of(first, second)) {
            jdbc.sql("""
                INSERT INTO maintenance_center(center_id,center_name,address,latitude,longitude,use_status,center_version)
                VALUES(?,?, '서울시',37.10,127.00,'DISABLED',3)
                """).params(center, center).update();
        }
        mvc.perform(get(CENTERS + "versions").with(fromService(FIELD_OPS, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.data[0].centerVersion").value(3));
        mvc.perform(get(CENTERS + "snapshots")
                        .param("centerIds", second, id(), first)
                        .with(fromService(FIELD_OPS, SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.data[0].centerId").value(second))
                .andExpect(jsonPath("$.data[1].centerId").value(first))
                .andExpect(jsonPath("$.data[1].useStatus").value("DISABLED"));
        mvc.perform(get(CENTERS + "snapshots")
                        .param("centerIds", first + "," + second)
                        .with(fromService(FIELD_OPS, SEOUL)))
                .andExpect(status().isBadRequest());
    }
}
