package com.moduta.account.application.signup;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.account.domain.AccountError;
import com.moduta.account.domain.AccountInputs;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Sql("/sql/migration/registrations.sql")
class TakeOverMigrationIntegrationTest {
    @org.springframework.test.context.DynamicPropertySource
    static void migrationKey(org.springframework.test.context.DynamicPropertyRegistry registry) {
        var key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        registry.add(
                "moduta.account.protection.migration.keys.1",
                () -> Base64.getEncoder().encodeToString(key));
    }

    static final String URL = "/internal/account/migrations/handovers";
    static final String AT = "2026-12-28T09:00:00+09:00";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    TakeOverMigration handover;

    private void end() {
        jdbc.sql("UPDATE tenant_followup SET ended_at=now()").update();
    }

    private TakeOverMigration.Item item(String id) {
        return new TakeOverMigration.Item(id, AT, "NO_RESPONSE");
    }

    private TakeOverMigration.Command command(String... ids) {
        return new TakeOverMigration.Command(
                "ORG", "batch", Arrays.stream(ids).map(this::item).toList());
    }

    private ResultActions call(TakeOverMigration.Command c) throws Exception {
        return mvc.perform(post(URL)
                .with(fromService(INTEGRATION, new TenantId("001")))
                .contentType("application/json")
                .content(json.writeValueAsBytes(c)));
    }

    private int count(String predicate) {
        return jdbc.sql("SELECT count(*) FROM migration_request WHERE " + predicate)
                .query(Integer.class)
                .single();
    }

    @Test
    @DisplayName("API-ACC-63 내부 인증 누락, 토큰과 관할 불일치, Integration 이외 호출을 거절한다")
    void caller() throws Exception {
        end();
        var body = json.writeValueAsBytes(command("001"));
        mvc.perform(post(URL).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(URL)
                        .with(fromService(INTEGRATION, new TenantId("002")).tenant(new TenantId("001")))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(URL)
                        .with(fromService(TENANT))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());
        assertThat(count("handover_ref IS NOT NULL")).isZero();
    }

    @Test
    @DisplayName("F-ACC-29 P2 운영 종료 미반영과 지자체·기관·이관 불일치는 묶음 전체를 거절한다")
    void scope() throws Exception {
        call(command("001"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_ENDED"));
        end();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES ('001','other','ORG')")
                .update();
        receipt("foreign", "002", "HELD");
        for (var c : List.of(
                command("new", "002"),
                command("new", "foreign"),
                new TakeOverMigration.Command("wrong", "batch", List.of(item("001"))),
                new TakeOverMigration.Command("ORG", "other", List.of(item("001"))))) {
            call(c).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("ACC_MIGRATION_SCOPE_MISMATCH"));
        }
        assertThat(count("handover_ref IS NOT NULL OR request_id='new'")).isZero();
    }

    @Test
    @DisplayName("API-ACC-63 빈 목록, 번호 중복, 필수값 누락과 길이·시각·미확정 사유 오류를 거절한다")
    void invalid() throws Exception {
        end();
        for (var c : List.of(
                command(),
                command("dup", "dup"),
                command(" "),
                command("a".repeat(41)),
                new TakeOverMigration.Command("ORG", "batch", null),
                new TakeOverMigration.Command("ORG", "batch", Collections.singletonList(null)),
                new TakeOverMigration.Command("ORG", "batch", List.of(new TakeOverMigration.Item("a", null, "HELD"))),
                new TakeOverMigration.Command(
                        "ORG", "batch", List.of(new TakeOverMigration.Item("a", "2026-02-30", "HELD"))),
                new TakeOverMigration.Command("ORG", "batch", List.of(new TakeOverMigration.Item("a", AT, "UNKNOWN"))),
                new TakeOverMigration.Command(null, "batch", List.of(item("a"))),
                new TakeOverMigration.Command("ORG", "x".repeat(41), List.of(item("a"))))) {
            call(c).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_INVALID_REQUEST"));
        }
        assertThat(count("handover_ref IS NOT NULL")).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100, 101})
    @DisplayName("API-ACC-63 1·100건은 증빙 다섯 필드만 반환하고 101건은 한 건도 저장하지 않는다")
    void limits(int size) throws Exception {
        end();
        var response =
                call(command(IntStream.range(0, size).mapToObj(i -> "lost-" + i).toArray(String[]::new)));
        if (size > 100) {
            response.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("ACC_BATCH_LIMIT_EXCEEDED"));
            assertThat(count("handover_ref IS NOT NULL")).isZero();
            return;
        }
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(size))
                .andExpect(jsonPath("$.data.items[0].length()").value(5))
                .andExpect(jsonPath("$.data.items[0].accountRequestId").value("lost-0"))
                .andExpect(jsonPath("$.data.items[0].isTakenOver").value(true))
                .andExpect(jsonPath("$.data.items[0].storedResult").value("NONE"))
                .andExpect(jsonPath("$.data.items[0].handoverRef").isNotEmpty())
                .andExpect(jsonPath("$.data.items[0].receivedAt").isNotEmpty());
        assertThat(count("status='RECEIVED' AND account_id IS NULL AND source_id IS NULL AND stored_result='NONE'"))
                .isEqualTo(size);
        assertThat(jdbc.sql("SELECT count(*) FROM account").query(Integer.class).single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private void receipt(String id, String tenant, String result) {
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES (?,?,'batch',?,?,repeat('a',64),?)
            """).params(id, tenant, tenant, tenant, result).update();
    }

    @Test
    @DisplayName("F-ACC-29 P2 최초 생성·연결과 접수만 남은 중복 요청은 같은 검사 판의 현재 결과만 인수한다")
    void duplicate() {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64)").update();
        receipt("dup", "002", "WAITING");
        receipt("bad", "002", "LINKED");
        jdbc.sql("UPDATE migration_receipt SET member_ref_hash=repeat('b',64) WHERE request_id='bad'")
                .update();
        end();
        assertThat(handover.execute("001", command("001")).items().getFirst().storedResult())
                .isEqualTo("CREATED");
        var reply = handover.execute("002", command("002", "dup", "bad"));
        assertThat(reply.items())
                .extracting(TakeOverMigration.Reply::storedResult)
                .containsExactly("LINKED", "LINKED", "HELD");
        assertThat(count("status='REGISTERED'")).isEqualTo(2);
        assertThat(count("status='RECEIVED' AND account_id IS NULL AND source_id IS NULL"))
                .isEqualTo(2);
        assertThatThrownBy(() -> jdbc.sql("UPDATE migration_request SET stored_result='NONE' WHERE request_id='dup'")
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("F-ACC-29 P2 등록 전 PASS 확인 보류 건은 계정 연결 없이 인수하고 재전송에도 최초 증빙만 남긴다")
    void takeOverPassHold() throws Exception {
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,phone_cipher)
            VALUES ('held','001','SYS',repeat('f',64),decode('01'||repeat('00',37),'hex'))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,tenant_id,source_id,phone_key,phone_key_version,result,input_hash)
            VALUES ('001','001','held',repeat('e',64),1,'CLEAR',repeat('e',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,
                                          first_result,first_reason,status,hold_reason,held_at)
            VALUES ('pass','001','batch','001','held',repeat('e',64),'HELD','PASS_REQUIRED','HELD','PASS_REQUIRED',now())
            """).update();
        end();
        var c = new TakeOverMigration.Command("ORG", "batch", List.of(new TakeOverMigration.Item("pass", AT, "HELD")));
        var first = passHoldProof(c);
        assertThat(first.handoverRef()).isNotBlank();
        assertThat(first.receivedAt()).isNotNull();
        assertThat(passHoldProof(c)).isEqualTo(first);
        assertThat(jdbc.sql("SELECT count(*) FROM handover_proof WHERE tenant_id='001' AND request_id='pass'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private TakeOverMigration.Reply passHoldProof(TakeOverMigration.Command c) throws Exception {
        var response = call(c).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].accountRequestId").value("pass"))
                .andExpect(jsonPath("$.data.items[0].isTakenOver").value(true))
                .andExpect(jsonPath("$.data.items[0].storedResult").value("HELD"))
                .andReturn()
                .getResponse();
        assertThat(count("""
            request_id='pass' AND status='HELD' AND hold_reason='PASS_REQUIRED'
            AND account_id IS NULL AND final_result IS NULL AND stored_result='HELD'
            AND source_id IN (SELECT source_id FROM migration_source WHERE source_id='held' AND account_id IS NULL)
            """)).isOne();
        assertThat(jdbc.sql("SELECT account_id FROM account")
                        .query(String.class)
                        .list())
                .containsExactly("pending");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
        return json.treeToValue(
                json.readTree(response.getContentAsByteArray()).at("/data/items/0"), TakeOverMigration.Reply.class);
    }

    @Test
    @DisplayName("F-ACC-29 P2 대기·보류·접수 거절·기록 없음은 구분하고 응답 유실 뒤 종료돼도 최초 증빙을 유지한다")
    void replay() {
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,phone_cipher,name_cipher)
            VALUES ('wait','001','SYS',repeat('e',64),decode('01'||repeat('00',37),'hex'),decode('01'||repeat('00',37),'hex'))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,tenant_id,source_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            VALUES ('001','001','wait',repeat('d',64),1,repeat('b',64),1,'CLEAR',repeat('d',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status)
            VALUES ('wait','001','batch','001','wait',repeat('d',64),'WAITING','WAITING')
            """).update();
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE source_id='001'")
                .update();
        receipt("reject", "001", "REJECTED");
        jdbc.sql("UPDATE migration_request SET hold_reason='PHONE_INVALID',held_at=now() WHERE request_id='001'")
                .update();
        end();
        var c = new TakeOverMigration.Command(
                "ORG",
                "batch",
                List.of(
                        item("wait"),
                        new TakeOverMigration.Item("001", AT, "HELD"),
                        item("reject"),
                        new TakeOverMigration.Item("missing", AT, "REF_MISMATCH")));
        var first = handover.execute("001", c);
        assertThat(first.items())
                .extracting(TakeOverMigration.Reply::storedResult)
                .containsExactly("WAITING", "HELD", "REJECTED", "NONE");
        jdbc.sql("UPDATE migration_request SET status='CLOSED',closed_at=now() WHERE request_id IN ('wait','002')")
                .update();
        assertThat(handover.execute("001", c)).isEqualTo(first);
        assertThat(handover.execute("002", command("002")).items().getFirst().storedResult())
                .isEqualTo("CLOSED");
        assertThat(count("unresolved_reason='REF_MISMATCH' AND last_checked_at='2026-12-28 00:00:00Z'"))
                .isOne();
    }

    @Test
    @DisplayName("API-ACC-62·63 다른 지역의 거절 접수와 인수가 동시에 같은 번호를 선점해도 한 관할만 남는다")
    void concurrentRegistration(@Autowired RegisterMigration register, @Autowired PrecheckMigration check)
            throws Exception {
        jdbc.sql("UPDATE tenant_followup SET ended_at=now() WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key)
            VALUES ('invalid','002','SYS',?)
            """).param(check.sourceKey("002", "SYS", "other")).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,tenant_id,source_id,result,input_hash,member_ref_hash)
            VALUES ('002','002','invalid','INVALID',repeat('d',64),?)
            """).param(AccountInputs.digest("ref")).update();
        var registration = new RegisterMigration.Command(
                "ORG",
                "legacy",
                "002",
                Instant.now(),
                "1",
                "batch",
                List.of(new RegisterMigration.Member("same", "SYS", "other", null, "ref", null)));
        var key = IdempotencyKey.of(
                "same-key",
                new RequestActor(RequestActor.Type.SERVICE, "002.integration"),
                new TenantId("002"),
                Map.of());
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                return register.execute(key, registration).outcomes().getFirst();
            });
            var b = pool.submit(() -> {
                start.await();
                try {
                    return handover.execute("001", command("same")).items().getFirst();
                } catch (BusinessException conflict) {
                    assertThat(conflict.getErrorCode()).isEqualTo(AccountError.ACC_MIGRATION_SCOPE_MISMATCH);
                    return null;
                }
            });
            var outcome = a.get(30, TimeUnit.SECONDS);
            var proof = b.get(30, TimeUnit.SECONDS);
            if (proof == null) {
                assertThat(outcome.result()).isEqualTo("REJECTED");
                assertThat(count("request_id='same'")).isZero();
            } else {
                assertThat(outcome.reason()).isEqualTo("REQUEST_CHANGED");
                assertThat(proof.storedResult()).isEqualTo("NONE");
                assertThat(handover.execute("001", command("same")).items()).containsExactly(proof);
            }
            assertThat(jdbc.sql("""
                SELECT count(*) FROM (
                    SELECT request_id FROM migration_receipt WHERE request_id='same'
                    UNION ALL SELECT request_id FROM migration_request WHERE request_id='same'
                ) claimed
                """).query(Integer.class).single()).isOne();
        }
    }

    @Test
    @DisplayName("F-ACC-29 P2 역순 동시 인수도 최초 참조·시각·결과와 증빙 한 건씩만 남긴다")
    void race() throws Exception {
        end();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                return handover.execute("001", command("x", "y"));
            });
            var b = pool.submit(() -> {
                start.await();
                return handover.execute("001", command("y", "x"));
            });
            assertThat(a.get(15, TimeUnit.SECONDS).items())
                    .containsExactlyElementsOf(
                            b.get(15, TimeUnit.SECONDS).items().reversed());
        }
        assertThat(count("handover_ref IS NOT NULL")).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(DISTINCT handover_ref) FROM handover_proof")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }
}
