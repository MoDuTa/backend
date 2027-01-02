package com.moduta.notification;

import static com.moduta.common.core.http.ModutaHeaders.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.common.web.testing.TrustedRequests.fromGateway;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-01 알림 수신 설정. API-NTF-01~03의 실제 헤더, HTTP 응답과 PostgreSQL 변경을 함께 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class AppPreferenceIntegrationTest {
    private static final String PREF = "/me/notification/app-preference", PUSH = "/me/notification/push-registration";
    private static final String EXPIRY = "2099-01-01T00:00:00Z";
    private static final byte[] CIPHER = new SecureRandom().generateSeed(32);
    private static final byte[] SEARCH = new SecureRandom().generateSeed(32);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transactions;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry r) {
        r.add("moduta.notification.push.cipher-key", () -> Base64.getEncoder().encodeToString(CIPHER));
        r.add("moduta.notification.push.search-key", () -> Base64.getEncoder().encodeToString(SEARCH));
    }

    private TrustedRequests user(String id, String session, String expiry) {
        var headers = fromGateway().user(id.equals("driver") ? DRIVER : CITIZEN, id);
        if (session != null) headers.header(SESSION_ID, session);
        if (expiry != null) headers.header(SESSION_ABSOLUTE_EXPIRES_AT, expiry);
        return headers;
    }

    private TrustedRequests citizen() {
        return user("citizen", "s1", EXPIRY);
    }

    private TrustedRequests driver() {
        return user("driver", "s2", EXPIRY);
    }

    private ResultActions view(TrustedRequests who, String device) throws Exception {
        return mvc.perform(get(PREF).with(who).param("deviceId", device)).andExpect(status().isOk());
    }

    private ResultActions write(TrustedRequests who, String path, Map<String, Object> body) throws Exception {
        return mvc.perform(put(path).with(who).contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private ResultActions save(TrustedRequests who, String device, long rev, String choice, String permission)
            throws Exception {
        return write(
                who, PREF, Map.of("deviceId", device, "revision", rev, "choice", choice, "osPermission", permission));
    }

    private ResultActions register(TrustedRequests who, String device, long rev, String token, String permission)
            throws Exception {
        Map<String, Object> data = new HashMap<>();
        data.put("deviceId", device);
        data.put("revision", rev);
        data.put("osPermission", permission);
        data.put("pushToken", token);
        return write(who, PUSH, data);
    }

    private ResultActions enable(String device) throws Exception {
        save(citizen(), device, 1, "ON", "GRANTED").andExpect(status().isOk());
        return register(citizen(), device, 2, "token-" + device, "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isRegistered").value(true));
    }

    private int registrations() {
        return jdbc.sql("SELECT count(*) FROM push_registration")
                .query(Integer.class)
                .single();
    }

    @Test
    @DisplayName("API-NTF-01 F-NTF-01 기본 1·A5 최초 조회는 선택과 등록을 만들지 않는다")
    void initial() throws Exception {
        view(citizen(), "a").andExpect(content().json("""
{"data":{"deviceId":"a","choice":"UNSET","osPermission":"UNKNOWN","revision":0,
"isRegistered":false,"unregisteredReason":"CHOICE_UNSET"}}
""", org.springframework.test.json.JsonCompareMode.STRICT));
        assertThat(jdbc.sql("SELECT count(*) FROM app_preference")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(registrations()).isZero();
    }

    @Test
    @DisplayName("API-NTF-02·03 F-NTF-01 기본 2~4·A5 배송기사 수신 동의 후에만 등록하며 토큰 원문은 응답하지 않는다")
    void driverRegistration() throws Exception {
        save(driver(), "a", 1, "ON", "GRANTED")
                .andExpect(status().isOk())
                .andExpect(content().json("""
{"data":{"deviceId":"a","choice":"ON","osPermission":"GRANTED","revision":1,
"isRegistered":false,"unregisteredReason":"NOT_REGISTERED","isApplied":true}}
""", org.springframework.test.json.JsonCompareMode.STRICT));
        assertThat(registrations()).isZero();
        var response = register(driver(), "a", 2, "driver-token", "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(8))
                .andExpect(jsonPath("$.data.isRegistered").value(true))
                .andExpect(jsonPath("$.data.isApplied").value(true))
                .andExpect(jsonPath("$.data.unregisteredReason").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.revision").value(2))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(response).doesNotContain("driver-token");
        assertThat(OffsetDateTime.parse(json.readTree(response)
                                .at("/data/absoluteExpiresAt")
                                .asString())
                        .toInstant())
                .isEqualTo(Instant.parse(EXPIRY));
        view(driver(), "a").andExpect(jsonPath("$.data.isRegistered").value(true));
        view(driver(), "b").andExpect(jsonPath("$.data.revision").value(0));
        view(citizen(), "a")
                .andExpect(jsonPath("$.data.choice").value("UNSET"))
                .andExpect(jsonPath("$.data.isRegistered").value(false));
        view(user("driver", "other", EXPIRY), "a")
                .andExpect(jsonPath("$.data.isRegistered").value(false));
        byte[] encrypted = jdbc.sql("SELECT token_cipher FROM push_registration")
                .query(byte[].class)
                .single();
        assertThat(new String(encrypted, StandardCharsets.UTF_8)).doesNotContain("driver-token");
        Cipher decrypt = Cipher.getInstance("AES/GCM/NoPadding");
        decrypt.init(
                Cipher.DECRYPT_MODE, new SecretKeySpec(CIPHER, "AES"), new GCMParameterSpec(128, encrypted, 0, 12));
        decrypt.updateAAD("a".getBytes(StandardCharsets.UTF_8));
        assertThat(new String(decrypt.doFinal(encrypted, 12, encrypted.length - 12), StandardCharsets.UTF_8))
                .isEqualTo("driver-token");
    }

    @Test
    @DisplayName("F-NTF-01 A1·A4 최초 차단은 꺼짐이고 다시 켜도 등록은 따로 한다")
    void initialDenial() throws Exception {
        save(citizen(), "a", 1, "ON", "DENIED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.choice").value("OFF"))
                .andExpect(jsonPath("$.data.unregisteredReason").value("OS_PERMISSION_DENIED"));
        save(citizen(), "a", 2, "ON", "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isRegistered").value(false));
        assertThat(registrations()).isZero();
    }

    @Test
    @DisplayName("F-NTF-01 A3·E1 복귀 시 OS 차단은 수신 선택과 다른 기기 등록을 유지한다")
    void denied() throws Exception {
        enable("a");
        enable("b");
        register(citizen(), "a", 3, null, "DENIED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.choice").value("ON"))
                .andExpect(jsonPath("$.data.unregisteredReason").value("OS_PERMISSION_DENIED"))
                .andExpect(jsonPath("$.data.isRegistered").value(false));
        view(citizen(), "b").andExpect(jsonPath("$.data.isRegistered").value(true));
        assertThat(registrations()).isOne();
    }

    @Test
    @DisplayName("F-NTF-01 A1·A3·E2 두 PUT은 같은 순서를 쓰고 끈 뒤에는 지연·중복 등록을 반영하지 않는다")
    void stale() throws Exception {
        enable("a");
        save(citizen(), "a", 2, "OFF", "DENIED")
                .andExpect(jsonPath("$.data.isApplied").value(false))
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        save(citizen(), "a", 4, "OFF", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        register(citizen(), "a", 3, "late", "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isApplied").value(false))
                .andExpect(jsonPath("$.data.revision").value(4))
                .andExpect(jsonPath("$.data.unregisteredReason").value("CHOICE_OFF"));
        register(citizen(), "a", 5, "later", "GRANTED")
                .andExpect(jsonPath("$.data.unregisteredReason").value("CHOICE_OFF"));
        register(citizen(), "b", 1, "early", "GRANTED")
                .andExpect(jsonPath("$.data.unregisteredReason").value("CHOICE_UNSET"));
        assertThat(registrations()).isZero();
    }

    @Test
    @DisplayName("F-NTF-01 E3 토큰이 없으면 같은 세션의 유효 등록만 유지한다")
    void unavailable() throws Exception {
        enable("a");
        register(citizen(), "a", 3, null, "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(3))
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        register(user("citizen", "s3", EXPIRY), "a", 4, null, "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isRegistered").value(false))
                .andExpect(jsonPath("$.data.unregisteredReason").value("TOKEN_UNAVAILABLE"));
        assertThat(registrations()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"session", "expiry", "expired"})
    @DisplayName("API-NTF-03 F-NTF-01 E4 세션 정보 누락·만료 시 본문으로 보충하지 않고 등록을 해제한다")
    void missing(String missing) throws Exception {
        enable("a");
        var who = user(
                "citizen",
                missing.equals("session") ? null : "s1",
                missing.equals("expiry") ? null : missing.equals("expired") ? "2020-01-01T00:00:00Z" : EXPIRY);
        write(
                        who,
                        PUSH,
                        Map.of(
                                "deviceId",
                                "a",
                                "revision",
                                3,
                                "osPermission",
                                "GRANTED",
                                "pushToken",
                                "abc",
                                "sessionId",
                                "forged",
                                "absoluteExpiresAt",
                                EXPIRY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.choice").value("ON"))
                .andExpect(jsonPath("$.data.isRegistered").value(false))
                .andExpect(jsonPath("$.data.unregisteredReason").value("SESSION_INFO_MISSING"))
                .andExpect(jsonPath("$.data.absoluteExpiresAt").value(org.hamcrest.Matchers.nullValue()));
        assertThat(registrations()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-NTF-01 E2 종료·탈퇴 표식은 삭제 전에도 조회에서 제외하고 두 PUT을 순서와 무관하게 거절한다")
    void blocked(boolean session) throws Exception {
        enable("a");
        jdbc.sql(
                        session
                                ? "INSERT INTO session_block(account_id,session_id,ended_at) VALUES ('citizen','s1',now())"
                                : "INSERT INTO account_block(account_id,withdrawn_at) VALUES ('citizen',now())")
                .update();
        view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(false));
        save(citizen(), "a", 2, "OFF", "GRANTED")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NTF_SESSION_ENDED"));
        register(citizen(), "a", 3, "late", "GRANTED")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NTF_SESSION_ENDED"));
        view(citizen(), "a").andExpect(jsonPath("$.data.revision").value(2));
        if (session)
            register(user("citizen", "s3", EXPIRY), "a", 4, "new", "GRANTED")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isRegistered").value(true));
    }

    @Test
    @DisplayName("API-NTF-01~03 F-NTF-01 E2 첫 등록 전 계정을 바꿔도 기기 전체의 최신 순서로 지연 요청을 거절한다")
    void switchAccountBeforeRegistration() throws Exception {
        save(citizen(), "a", 7, "ON", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        view(driver(), "a")
                .andExpect(jsonPath("$.data.revision").value(7))
                .andExpect(jsonPath("$.data.choice").value("UNSET"))
                .andExpect(jsonPath("$.data.osPermission").value("UNKNOWN"));
        save(driver(), "a", 8, "OFF", "DENIED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        assertThat(jdbc.sql("SELECT count(*) FROM device_cursor WHERE device_id='a'")
                        .query(Integer.class)
                        .single())
                .isZero();

        register(citizen(), "a", 8, "late", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(false))
                .andExpect(jsonPath("$.data.revision").value(8))
                .andExpect(jsonPath("$.data.choice").value("ON"))
                .andExpect(jsonPath("$.data.osPermission").value("GRANTED"));
        assertThat(registrations()).isZero();
        register(citizen(), "a", 9, "current", "GRANTED")
                .andExpect(jsonPath("$.data.isRegistered").value(true));
    }

    @Test
    @DisplayName("F-NTF-01 A3·E2 계정 전환 전의 등록과 늦은 저장은 새 계정의 등록을 바꾸지 않는다")
    void switchAccount() throws Exception {
        enable("a");
        save(driver(), "a", 4, "ON", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        assertThat(registrations()).isZero();
        register(driver(), "a", 5, "token-a", "GRANTED")
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        register(citizen(), "a", 3, "old", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(false))
                .andExpect(jsonPath("$.data.revision").value(5));
        save(citizen(), "a", 5, "OFF", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(false))
                .andExpect(jsonPath("$.data.choice").value("ON"));
        view(driver(), "a").andExpect(jsonPath("$.data.isRegistered").value(true));
        assertThat(registrations()).isOne();
    }

    @Test
    @DisplayName("F-NTF-01 A3 토큰 교체와 다른 기기의 동일 토큰 등록은 마지막 연결만 유지한다")
    void replaceToken() throws Exception {
        enable("a");
        var old = jdbc.sql("SELECT token_key FROM push_registration")
                .query(String.class)
                .single();
        register(citizen(), "a", 3, "changed", "GRANTED").andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT token_key FROM push_registration")
                        .query(String.class)
                        .single())
                .isNotEqualTo(old);
        save(driver(), "b", 1, "ON", "GRANTED").andExpect(status().isOk());
        register(driver(), "b", 2, "changed", "GRANTED")
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(false));
        assertThat(registrations()).isOne();
    }

    @Test
    @DisplayName("API-NTF-01~03 F-NTF-01 필수 값·형식·범위를 검증하고 원문을 노출하지 않는다")
    void invalid() throws Exception {
        invalid(mvc.perform(get(PREF).with(citizen())));
        invalid(mvc.perform(get(PREF).param("deviceId", " ").with(citizen())));
        invalid(save(user("citizen", null, EXPIRY), "a", 1, "ON", "GRANTED"));
        invalid(save(citizen(), "a", 1, "UNSET", "GRANTED"));
        invalid(save(citizen(), "a", 0, "ON", "GRANTED"));
        invalid(save(citizen(), "a", 9007199254740992L, "ON", "GRANTED"));
        invalid(register(citizen(), "a", 1, "secret-example", "UNKNOWN"));
        invalid(register(citizen(), "a", 1, "x".repeat(4097), "GRANTED"));
        invalid(register(citizen(), "a".repeat(201), 1, null, "GRANTED"));
        for (Object revision : List.of("1", 1.2, true)) {
            invalid(write(citizen(), PUSH, Map.of("deviceId", "a", "revision", revision, "osPermission", "GRANTED")));
        }
        invalid(write(
                citizen(), PUSH, Map.of("deviceId", "a", "revision", 1, "osPermission", "GRANTED", "pushToken", 123)));
        invalid(write(citizen(), PREF, Map.of()));
        save(citizen(), "a".repeat(200), 9007199254740991L, "OFF", "UNKNOWN").andExpect(status().isOk());
    }

    private void invalid(ResultActions response) throws Exception {
        assertThat(response.andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("NTF_INVALID_REQUEST"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .doesNotContain("secret-example");
    }

    @Test
    @DisplayName("F-NTF-01 E2 같은 기기에서 끄기와 등록이 동시에 와도 높은 순서의 꺼짐이 남는다")
    void concurrentOff() throws Exception {
        enable("a");
        race(() -> save(citizen(), "a", 4, "OFF", "GRANTED"), () -> register(citizen(), "a", 3, "next", "GRANTED"));
        view(citizen(), "a")
                .andExpect(jsonPath("$.data.revision").value(4))
                .andExpect(jsonPath("$.data.choice").value("OFF"));
        assertThat(registrations()).isZero();
    }

    @Test
    @DisplayName("API-NTF-03 F-NTF-01 E2 두 계정이 같은 기기에 동시에 처음 등록해도 높은 순서의 등록만 남는다")
    void concurrentFirstRegistration() throws Exception {
        save(citizen(), "a", 1, "ON", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        save(driver(), "a", 2, "ON", "GRANTED")
                .andExpect(jsonPath("$.data.isApplied").value(true));
        race(
                () -> register(citizen(), "a", 3, "older", "GRANTED"),
                () -> register(driver(), "a", 4, "newer", "GRANTED"));
        view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(false));
        view(driver(), "a")
                .andExpect(jsonPath("$.data.revision").value(4))
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        assertThat(registrations()).isOne();
    }

    @Test
    @DisplayName("F-NTF-01 R-NTF-04 서로 다른 기기가 같은 토큰을 동시에 등록해도 유효 등록은 하나다")
    void concurrentToken() throws Exception {
        save(citizen(), "a", 1, "ON", "GRANTED").andExpect(status().isOk());
        save(driver(), "b", 1, "ON", "GRANTED").andExpect(status().isOk());
        race(
                () -> register(citizen(), "a", 2, "shared", "GRANTED"),
                () -> register(driver(), "b", 2, "shared", "GRANTED"));
        assertThat(registrations()).isOne();
    }

    private void race(Callable<ResultActions> a, Callable<ResultActions> b) throws Exception {
        var gate = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return a.call();
            });
            var second = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return b.call();
            });
            first.get(30, TimeUnit.SECONDS).andExpect(status().isOk());
            second.get(30, TimeUnit.SECONDS).andExpect(status().isOk());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("F-NTF-01 롤백하면 이전 기기 등록과 두 기기 순서가 복원된다")
    void rollback() throws Exception {
        enable("a");
        save(driver(), "b", 1, "ON", "GRANTED").andExpect(status().isOk());
        transactions.executeWithoutResult(tx -> {
            try {
                register(driver(), "b", 2, "token-a", "GRANTED")
                        .andExpect(jsonPath("$.data.isRegistered").value(true));
                view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(false));
                tx.setRollbackOnly();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(true));
        view(driver(), "b")
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.isRegistered").value(false));
    }

    @Test
    @DisplayName("F-NTF-01 E4 계정 전환 후 만료 시각이 없어도 이전 계정의 등록을 남기지 않는다")
    void switchWithoutExpiry() throws Exception {
        save(driver(), "a", 1, "ON", "GRANTED").andExpect(status().isOk());
        save(citizen(), "a", 2, "ON", "GRANTED").andExpect(status().isOk());
        register(citizen(), "a", 3, "token-a", "GRANTED")
                .andExpect(jsonPath("$.data.isRegistered").value(true));
        register(user("driver", "s2", null), "a", 4, "changed", "GRANTED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unregisteredReason").value("SESSION_INFO_MISSING"));
        assertThat(registrations()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-NTF-01 E2 최초 조회 뒤 탈퇴가 확정돼도 두 PUT은 409로 거절하고 변경을 되돌린다")
    void withdrawalDuringWrite(boolean saving) throws Exception {
        enable("a");
        String lock = saving
                ? "SELECT device_id FROM app_preference FOR UPDATE"
                : "SELECT device_id FROM push_registration FOR UPDATE";
        var result = whileLocked(
                lock,
                () -> saving
                        ? save(citizen(), "a", 3, "OFF", "GRANTED")
                        : register(citizen(), "a", 3, "next", "GRANTED"),
                () -> jdbc.sql("INSERT INTO account_block(account_id,withdrawn_at) VALUES ('citizen',now())")
                        .update());
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NTF_SESSION_ENDED"));
        view(citizen(), "a").andExpect(jsonPath("$.data.revision").value(2));
        assertThat(registrations()).isOne();
    }

    @Test
    @DisplayName("F-NTF-01 E4 중복 토큰 잠금 대기 중 만료되면 기존 토큰의 다른 기기 연결은 복원한다")
    void expiryDuringRegistration() throws Exception {
        enable("a");
        save(driver(), "b", 1, "ON", "GRANTED").andExpect(status().isOk());
        var deadline = Instant.now().plusSeconds(4);
        var result = whileLocked(
                "SELECT device_id FROM push_registration FOR UPDATE",
                () -> register(user("driver", "s2", deadline.toString()), "b", 2, "token-a", "GRANTED"),
                () -> jdbc.sql("SELECT pg_sleep_until(?)")
                        .param(deadline.atOffset(ZoneOffset.UTC))
                        .query()
                        .singleRow());
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unregisteredReason").value("SESSION_INFO_MISSING"));
        view(citizen(), "a").andExpect(jsonPath("$.data.isRegistered").value(true));
    }

    private ResultActions whileLocked(String lock, Callable<ResultActions> request, Runnable duringWait)
            throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        try {
            var pending = transactions.execute(tx -> {
                jdbc.sql(lock).query().singleRow();
                var future = worker.submit(request);
                long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (!jdbc.sql(
                                "SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid)))")
                        .query(Boolean.class)
                        .single()) {
                    if (future.isDone() || System.nanoTime() > limit) throw new AssertionError("요청이 잠금 대기에 들어가지 않았습니다");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                }
                duringWait.run();
                return future;
            });
            return Objects.requireNonNull(pending).get(30, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
        }
    }
}
