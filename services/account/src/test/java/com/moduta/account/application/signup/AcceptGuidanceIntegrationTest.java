package com.moduta.account.application.signup;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-23 지자체 상태 변경 반영 P1·E4. 종료 후 기관별 전체 명단을 검증한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Sql("/sql/migration/registrations.sql")
class AcceptGuidanceIntegrationTest {
    private static final String URL = "/internal/account/migrations/guidance-lists";
    private static final String TRACE = "0193d4e7-1da0-7fa4-a501-f4c7b1632976";
    private static final String CONFLICT = "ACC_GUIDANCE_CONFLICT";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReadHandoverProofs proofs;

    @Autowired
    TakeOverMigration handover;

    @BeforeEach
    void end() {
        jdbc.sql("UPDATE tenant_followup SET applied_no=17,latest_no=19,ended_at=now()")
                .update();
    }

    private String body(long version, String... ids) {
        return json.writeValueAsString(
                new AcceptGuidance.Command(17, "ORG", "batch", version, Integer.toString(ids.length), List.of(ids)));
    }

    private MockHttpServletRequestBuilder request(String tenant, String key, String body) {
        return post(URL)
                .with(fromService(INTEGRATION, new TenantId(tenant)).idempotencyKey(key))
                .header("X-Request-ID", TRACE)
                .contentType("application/json")
                .content(body);
    }

    private ResultActions submit(String key, String body) throws Exception {
        return mvc.perform(request("001", key, body));
    }

    private void reject(ResultActions action, String code) throws Exception {
        action.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));
    }

    private ReadHandoverProofs.Guidance latest() {
        return proofs.execute("001", 17).scopes().getFirst().guidance();
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }

    @Test
    @DisplayName("API-ACC-78 지역 Integration의 내부 인증과 지자체 토큰, 요청 번호와 멱등 키를 확인한다")
    void auth() throws Exception {
        mvc.perform(post(URL)).andExpect(status().isUnauthorized());
        mvc.perform(post(URL)
                        .with(fromService(TENANT).idempotencyKey("t"))
                        .contentType("application/json")
                        .header("X-Request-ID", TRACE)
                        .content(body(1)))
                .andExpect(status().isForbidden());
        mvc.perform(post(URL).with(fromService(INTEGRATION, new TenantId("002")).tenant(new TenantId("001"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(URL)
                        .with(fromService(INTEGRATION, new TenantId("001")))
                        .header("X-Request-ID", TRACE)
                        .contentType("application/json")
                        .content(body(1)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL)
                        .with(fromService(INTEGRATION, new TenantId("001")).idempotencyKey("k"))
                        .header("X-Request-ID", "bad")
                        .contentType("application/json")
                        .content(body(1)))
                .andExpect(status().isBadRequest());
        submit("a".repeat(81), body(1)).andExpect(status().isBadRequest());
        assertThat(latest()).isNull();
    }

    @Test
    @DisplayName("API-ACC-78 빈 배열도 필수이며 숫자 변환·잘못된 번호·개인정보 원문은 받지 않는다")
    void malformed() throws Exception {
        String b = body(1, "A");
        for (String invalid : List.of(
                b.replace("[\"A\"]", "null"),
                b.replace("[\"A\"]", "[null]"),
                b.replace("[\"A\"]", "[1]"),
                b.replace("\"A\"", "\"\""),
                b.replace("\"A\"", "\"" + "x".repeat(41) + "\""),
                b.replace("\"1\"", "1"),
                b.replace("\"1\"", "\"-1\""),
                b.replace("\"1\"", "\"1.0\""),
                b.replace(":17", ":\"17\""),
                b.replace(":17", ":0"),
                b.replace(":17", ":17.0"),
                b.replace("ORG", " "),
                body(0),
                body(9007199254740992L),
                b.replace("{", "{\"phone\":\"forbidden\","))) {
            submit("invalid", invalid).andExpect(status().isBadRequest());
        }
        assertThat(count("idempotency_key")).isZero();
        assertThat(latest()).isNull();
    }

    @Test
    @DisplayName("F-ACC-23 E4 실제 종료 전에는 재시도할 수 있고 최신 변경 번호나 다른 기관·이관은 거절한다")
    void scope() throws Exception {
        jdbc.sql("UPDATE tenant_followup SET ended_at=NULL WHERE tenant_id='001'")
                .update();
        reject(submit("key", body(1)), "ACC_TENANT_NOT_ENDED");
        end();
        for (String value : List.of("ORG", "batch", "17"))
            reject(submit(value, body(1).replace(value, "19")), "ACC_MIGRATION_SCOPE_MISMATCH");
        assertThat(latest()).isNull();
        submit("key", body(1)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("F-ACC-23 P1 미수신과 명시적 0건을 구별하고 다른 지역 보류 건이 남은 계정을 보호한다")
    void empty() throws Exception {
        jdbc.sql("UPDATE migration_request SET hold_reason='PHONE_INVALID',held_at=now() WHERE tenant_id='002'")
                .update();
        assertThat(latest()).isNull();
        submit("same", body(1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedCount").value("0"))
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(1, "0", true));
        assertThat(count("account WHERE status='FIRST_LOGIN'")).isOne();
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='002' AND hold_reason='PHONE_INVALID' AND status='REGISTERED'"))
                .isOne();
        assertThat(count("migration_request WHERE tenant_id='001' AND close_reason='TENANT_ENDED'"))
                .isOne();
        mvc.perform(request("002", "same", body(1, "002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(count("account")).isZero();
        assertThat(count("migration_request WHERE hold_reason IS NOT NULL OR account_id IS NOT NULL"))
                .isZero();
        assertThat(count("migration_match")).isZero();
        assertThat(count("outbox_event")).isZero();
        submit("again", body(2, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
    }

    @Test
    @DisplayName("API-ACC-78 100건을 초과해도 받은 건수와 확인된 번호만 회신하고 미확인은 같은 키로 다시 판정한다")
    void partial() throws Exception {
        var ids =
                IntStream.rangeClosed(1, 101).mapToObj(i -> "%03d".formatted(i)).toArray(String[]::new);
        var b = body(1, ids);
        submit("partial", b)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedCount").value("101"))
                .andExpect(jsonPath("$.data.isVerified").value(false))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001")));
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(1, "101", false));
        assertThat(count("migration_request WHERE status='CLOSED'")).isZero();
        assertThat(count("idempotency_key WHERE response_status IS NULL")).isOne();
        jdbc.sql("DELETE FROM guidance_member").update();
        Collections.reverse(Arrays.asList(ids));
        submit("partial", body(1, ids))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001")));
        reject(submit("partial", body(2)), "ACC_KEY_CONFLICT");
        submit("new", body(2, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(2, "1", true));
    }

    @Test
    @DisplayName("F-ACC-23 E4 중복·건수 오류와 최신 판 충돌은 커밋하고 높은 판이 검증될 때까지 보류한다")
    void conflicts() throws Exception {
        reject(submit("dup", body(1, "001", "001")), CONFLICT);
        reject(submit("count", body(2, "001").replace("\"1\"", "\"0\"")), CONFLICT);
        assertThat(count("migration_request WHERE status='CLOSED'")).isZero();
        submit("ok", body(3, "001")).andExpect(status().isOk());
        reject(submit("conflict", body(3)), CONFLICT);
        reject(submit("conflict", body(3)), CONFLICT);
        reject(submit("repeat", body(3, "001")), CONFLICT);
        assertThat(latest().isVerified()).isFalse();
        assertThat(count("guidance_member")).isZero();
        assertThat(count("idempotency_key WHERE response_status=409")).isEqualTo(4);
        submit("ok", body(3, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest().isVerified()).isFalse();
        submit("next", body(4)).andExpect(status().isOk());
        reject(submit("late", body(3, "001")), CONFLICT);
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(4, "0", true));
    }

    @Test
    @DisplayName("F-ACC-23 P1 미연결 대기·보류는 검증 뒤 닫고 이후 버전에서도 연결 이력으로 쓰지 않는다")
    void unlinked() throws Exception {
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,phone_cipher,name_cipher)
            VALUES ('wait','001','SYS',repeat('e',64),decode('01'||repeat('00',37),'hex'),decode('01'||repeat('00',37),'hex')),
                   ('held','001','SYS',repeat('f',64),decode('01'||repeat('00',37),'hex'),NULL)
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,tenant_id,source_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            VALUES ('001','001','wait',repeat('d',64),1,repeat('b',64),1,'CLEAR',repeat('d',64)),
                   ('001','001','held',repeat('e',64),1,NULL,NULL,'CLEAR',repeat('e',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status,hold_reason,held_at)
            VALUES ('wait','001','batch','001','wait',repeat('d',64),'WAITING','WAITING',NULL,NULL),
                   ('held','001','batch','001','held',repeat('e',64),'HELD','HELD','PASS_REQUIRED',now())
            """).update();
        submit("pending", body(1, "wait", "held"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(count("migration_source WHERE is_closed")).isZero();
        submit("empty", body(2)).andExpect(status().isOk());
        assertThat(count("migration_request WHERE close_reason='TENANT_ENDED' AND hold_reason IS NULL"))
                .isEqualTo(3);
        assertThat(count("migration_source WHERE is_closed AND phone_cipher IS NULL AND name_cipher IS NULL"))
                .isEqualTo(3);
        assertThat(count("migration_match WHERE source_id IN ('wait','held')")).isZero();
        submit("again", body(3, "wait", "held", "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(false))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001")));
    }

    @Test
    @DisplayName("F-ACC-23 P1·API-ACC-77 원 등록으로 임의 치환하지 않고 종료 전후 최초 인수 증빙을 보존한다")
    void proofsPreserved() throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64)").update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('dup','001','batch','001','001',repeat('a',64),'WAITING')
            """).update();
        var items = List.of("001", "dup").stream()
                .map(id -> new TakeOverMigration.Item(id, "2026-12-28T09:00:00+09:00", "NO_RESPONSE"))
                .toList();
        var command = new TakeOverMigration.Command("ORG", "batch", items);
        var initial = handover.execute("001", command);
        var before = proofs.execute("001", 17).scopes().getFirst().items();
        // 접수와 등록의 자료 참조가 달라졌다면 인수 증빙만으로는 확인할 수 없다.
        jdbc.sql("UPDATE migration_receipt SET member_ref_hash=repeat('b',64) WHERE request_id='dup'")
                .update();
        submit("dup", body(1, "dup", "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001")))
                .andExpect(jsonPath("$.data.isVerified").value(false));
        submit("verified", body(2, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.endAppliedNo").value(17))
                .andExpect(jsonPath("$.data.legacyOrgId").value("ORG"))
                .andExpect(jsonPath("$.data.migrationRef").value("batch"))
                .andExpect(jsonPath("$.data.listVersion").value(2))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(proofs.execute("001", 17).scopes().getFirst().items()).isEqualTo(before);
        assertThat(handover.execute("001", command)).isEqualTo(initial);
    }

    @Test
    @DisplayName("F-ACC-23 P1·F-ACC-29 P2 중복 접수의 최초 LINKED는 명단에 제출한 번호의 현재 연결을 증명하지 않는다")
    void linkedReceiptAndOriginalRegistration() throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE tenant_id='002'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('dup','002','batch','002','002',repeat('a',64),'WAITING')
            """).update();
        var item = new TakeOverMigration.Item("dup", "2026-12-28T09:00:00+09:00", "NO_RESPONSE");
        var command = new TakeOverMigration.Command("ORG", "batch", List.of(item));
        var initial = handover.execute("002", command);
        assertThat(initial.items().getFirst().storedResult()).isEqualTo("LINKED");
        assertThat(count("migration_request WHERE request_id='dup' AND status='RECEIVED' AND account_id IS NULL"))
                .isOne();
        var evidence = proofs.execute("002", 17).scopes().getFirst().items();

        // 자료 참조가 파기되면 과거 인수 결과로 연결을 대신할 수 없다.
        jdbc.sql("DELETE FROM migration_receipt WHERE request_id='dup'").update();
        mvc.perform(request("002", "receipt", body(1, "dup")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedCount").value("1"))
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty())
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(count("migration_request WHERE request_id='002' AND status='REGISTERED'"))
                .isOne();
        mvc.perform(request("002", "original", body(2, "002")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("002")))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(count("migration_request WHERE request_id='002' AND close_reason='TENANT_ENDED'"))
                .isOne();
        mvc.perform(request("002", "replace", body(3, "002", "dup", "001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedCount").value("3"))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("002")))
                .andExpect(jsonPath("$.data.isVerified").value(false));
        var latest = proofs.execute("002", 17).scopes().getFirst();
        assertThat(latest.guidance()).isEqualTo(new ReadHandoverProofs.Guidance(3, "3", false));
        assertThat(latest.items()).isEqualTo(evidence);
        assertThat(handover.execute("002", command)).isEqualTo(initial);
    }

    @Test
    @DisplayName("F-ACC-23 P1 자료 참조 오류 접수에 남은 기대값으로 제출 번호를 검증하지 않는다")
    void rejectedReferenceIsNotEvidence() throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE tenant_id='001'")
                .update();
        // 참조 오류 기록 도입 전후의 스키마에 같은 접수 증빙을 넣는다.
        jdbc.sql("""
            INSERT INTO migration_receipt
            SELECT * FROM jsonb_populate_record(NULL::migration_receipt, jsonb_build_object(
                'request_id','wrong','tenant_id','001','migration_id','batch','source_id','001','check_id','001',
                'member_ref_hash',repeat('a',64),'rejected_ref_hash',repeat('f',64),
                'first_result','HELD','first_reason','DATA_REF_MISMATCH'))
            """).update();
        submit("wrong", body(1, "wrong", "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001")))
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(count("migration_request WHERE request_id='001' AND status='REGISTERED'"))
                .isOne();
    }

    @Test
    @DisplayName("F-ACC-23 P1 원 등록 LINKED의 중복 번호만 확인해도 운영 종료 뒤 인수 증빙과 제출 번호를 유지한다")
    void linkedReceiptOnly() throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE tenant_id='002'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('dup','002','batch','002','002',repeat('a',64),'WAITING')
            """).update();
        var command = new TakeOverMigration.Command(
                "ORG", "batch", List.of(new TakeOverMigration.Item("dup", "2026-12-28T09:00:00+09:00", "NO_RESPONSE")));
        var proof = handover.execute("002", command);
        assertThat(proof.items().getFirst().storedResult()).isEqualTo("LINKED");
        for (int version : List.of(1, 2)) {
            mvc.perform(request("002", "only-" + version, body(version, "dup")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.receivedCount").value("1"))
                    .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("dup")))
                    .andExpect(jsonPath("$.data.isVerified").value(true));
            assertThat(count("migration_request WHERE request_id='002' AND close_reason='TENANT_ENDED'"))
                    .isOne();
            assertThat(handover.execute("002", command)).isEqualTo(proof);
        }
    }

    @Test
    @DisplayName("F-ACC-23 P1 접수 번호만 회신하고 원 등록과 함께 제출해도 안내는 한 번만 한다")
    void receiptOnlyAndCombinedList() throws Exception {
        activateCitizen();
        end();
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('dup','001','batch','001','001',repeat('a',64),'LINKED')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_guidance(request_id,tenant_id,legacy_org_id,org_name,service_name,ended_at,reason,contact,expires_at)
            SELECT '001','001','ORG','기관','서비스',ended_at,'미완료','문의',now()+interval '1 day'
            FROM tenant_followup WHERE tenant_id='001'
            """).update();
        submit("only", body(1, "dup"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("dup")))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(count("visible_migration_notice WHERE account_id='pending'")).isOne();
        var command = new TakeOverMigration.Command(
                "ORG", "batch", List.of(new TakeOverMigration.Item("dup", "2026-12-28T09:00:00+09:00", "NO_RESPONSE")));
        var proof = handover.execute("001", command);
        assertThat(proof.items().getFirst().storedResult()).isEqualTo("CREATED");
        submit("after-handover", body(2, "dup"))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("dup")))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        submit("both", body(3, "dup", "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("001", "dup")))
                .andExpect(jsonPath("$.data.receivedCount").value("2"))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(3, "2", true));
        assertThat(count("guidance_member")).isOne();
        assertThat(count("visible_migration_notice WHERE account_id='pending'")).isOne();
        reject(submit("conflict", body(4, "dup", "dup")), CONFLICT);
        jdbc.sql("""
            UPDATE account SET status='WITHDRAWN',withdrawn_at=now(),login_id=NULL,password_hash=NULL
            WHERE account_id='pending'
            """).update();
        submit("withdrawn", body(5, "dup"))
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty())
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(count("visible_migration_notice")).isZero();
        assertThat(handover.execute("001", command)).isEqualTo(proof);
    }

    @Test
    @DisplayName("F-ACC-23 P1 탈퇴 뒤 새 명단은 과거의 연결 인수 결과로 검증하지 않는다")
    void withdrawnAfterHandover() throws Exception {
        activateCitizen();
        end();
        var item = new TakeOverMigration.Item("001", "2026-12-28T09:00:00+09:00", "NO_RESPONSE");
        var command = new TakeOverMigration.Command("ORG", "batch", List.of(item));
        var initial = handover.execute("001", command);
        assertThat(initial.items().getFirst().storedResult()).isEqualTo("CREATED");
        submit("before", body(1, "001")).andExpect(jsonPath("$.data.isVerified").value(true));

        // 탈퇴 정리와 독립적으로 명단 자체의 소유자 검사를 확인한다.
        jdbc.sql("""
            UPDATE account SET status='WITHDRAWN',withdrawn_at=now(),login_id=NULL,password_hash=NULL
            WHERE account_id='pending'
            """).update();
        submit("after", body(2, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty())
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(count("guidance_member")).isZero();
        assertThat(handover.execute("001", command)).isEqualTo(initial);
    }

    @Test
    @DisplayName("F-ACC-23 P1 같은 지역의 다른 기관·이관은 닫지 않고 이미 정상 전환한 계정도 유지한다")
    void otherScope() throws Exception {
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001','OTHER')")
                .update();
        jdbc.sql("INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES ('001','other','OTHER')")
                .update();
        submit("other", body(1).replace("ORG", "OTHER").replace("batch", "other"))
                .andExpect(status().isOk());
        assertThat(count("migration_request WHERE status='REGISTERED'")).isEqualTo(2);
        activateCitizen();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status,first_reason)
            VALUES ('previous','001','batch','001','001',repeat('d',64),'HELD','HELD','NAME_MISMATCH')
            """).update();
        end();
        submit("active", body(1, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(count("migration_request WHERE status='REGISTERED'")).isEqualTo(2);
        assertThat(count("migration_source WHERE is_closed")).isZero();
        assertThat(count("account WHERE status='ACTIVE'")).isOne();
    }

    @Test
    @DisplayName("F-ACC-23 E4 동시 제출한 같은 판의 두 명단 중 하나만 성공하고 충돌한 최신 판은 보류한다")
    void concurrent() throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return submit("a", body(1)).andReturn().getResponse().getStatus();
            });
            var second = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return submit("b", body(1, "001")).andReturn().getResponse().getStatus();
            });
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(latest().isVerified()).isFalse();
        assertThat(count("guidance_member")).isZero();
        assertThat(count("idempotency_key WHERE response_status IS NOT NULL")).isEqualTo(2);
    }

    @Autowired
    org.flywaydb.core.Flyway flyway;

    @Test
    @DisplayName("F-ACC-23 P1 멱등 응답 저장 실패 시 명단과 종료·파기를 함께 되돌리고 같은 키로 재시도한다")
    void rollback() throws Exception {
        mvc.perform(request("002", "second", body(1))).andExpect(status().isOk());
        var owner = JdbcClient.create(flyway.getConfiguration().getDataSource());
        owner.sql(
                        "ALTER TABLE central_account.idempotency_key ADD CONSTRAINT fail_guidance CHECK (idempotency_key<>'fail' OR response_status IS NULL)")
                .update();
        try {
            submit("fail", body(1, "001")).andExpect(status().is5xxServerError());
            assertThat(latest()).isNull();
            assertThat(count("idempotency_key WHERE idempotency_key='fail'")).isZero();
            assertThat(count("migration_request WHERE status='REGISTERED' AND account_id='pending'"))
                    .isOne();
            assertThat(count("account")).isOne();
            assertThat(count("guidance_member")).isZero();
        } finally {
            owner.sql("ALTER TABLE central_account.idempotency_key DROP CONSTRAINT fail_guidance")
                    .update();
        }
        submit("fail", body(1, "001")).andExpect(status().isOk());
        assertThat(count("account")).isZero();
    }

    @Test
    @DisplayName("F-ACC-23 P1·F-ACC-24 명단을 기다리던 중 보관 기한이 지나면 만료 사유로 닫는다")
    void expired() throws Exception {
        jdbc.sql("UPDATE tenant_followup SET service_opened_at=now()-interval '4 years' WHERE tenant_id='001'")
                .update();
        submit("pastDue", body(1, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(false))
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty());
        assertThat(latest().isVerified()).isFalse();
        submit("expiry", body(2)).andExpect(status().isOk());
        assertThat(
                        count(
                                "migration_request WHERE tenant_id='001' AND close_reason='RETENTION_EXPIRED' AND close_type='LINK_CLOSED'"))
                .isOne();
        submit("after", body(3, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(false));
    }

    @Test
    @DisplayName("F-ACC-23 P1 접수만 남은 미연결 보류도 빈 명단 검증 뒤 원천과 대조값을 정리한다")
    void heldReceipt() throws Exception {
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,legacy_member_cipher)
            VALUES ('unavailable','001','SYS',repeat('e',64),decode('01'||repeat('00',37),'hex'))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,tenant_id,source_id,phone_key,phone_key_version,result,input_hash)
            VALUES ('001','001','unavailable',repeat('d',64),1,'CLEAR',repeat('d',64))
            """).update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result,first_reason)
            VALUES ('hold','001','batch','unavailable','001',repeat('a',64),'HELD','SOURCE_UNAVAILABLE')
            """).update();
        submit("zero", body(1)).andExpect(status().isOk());
        assertThat(
                        count(
                                "migration_source WHERE source_id='unavailable' AND is_closed AND legacy_member_cipher IS NULL"))
                .isOne();
        assertThat(count("migration_match WHERE source_id='unavailable'")).isZero();
        assertThat(count("migration_receipt WHERE request_id='hold' AND first_result='HELD'"))
                .isOne();
    }

    @Test
    @DisplayName("API-ACC-78 같은 키의 최신 판 내용 충돌은 최초 회신을 보존하되 철거 검증은 보류한다")
    void sameKeyConflict() throws Exception {
        submit("one", body(1, "001")).andExpect(status().isOk());
        reject(submit("one", body(1)), "ACC_KEY_CONFLICT");
        assertThat(latest().isVerified()).isFalse();
        submit("one", body(1, "001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest().isVerified()).isFalse();
        submit("two", body(2)).andExpect(status().isOk());
        reject(submit("huge", body(2).replace("\"0\"", "\"999999999999999999999\"")), CONFLICT);
        assertThat(latest().isVerified()).isFalse();
        submit("three", body(3)).andExpect(status().isOk());
        reject(submit("one", body(1)), "ACC_KEY_CONFLICT");
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(3, "0", true));
        reject(submit("large", body(4).replace("\"0\"", "\"999999999999999999999\"")), CONFLICT);
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(4, "0", false));
        reject(submit("corrected", body(4)), CONFLICT);
        submit("higher", body(5)).andExpect(status().isOk());
        assertThat(latest().isVerified()).isTrue();
    }

    @Test
    @DisplayName("F-ACC-23 P1 101건 전체 검증과 순서만 바뀐 명단 재전송은 같은 확정 응답을 돌려준다")
    void large() throws Exception {
        jdbc.sql("UPDATE tenant_followup SET ended_at=NULL WHERE tenant_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,
                    retention_years,retention_final_id,retention_previous_id,retention_source_version)
            SELECT 'item'||i,'001','SYS',lpad(to_hex(i),64,'0'),3,'f1','roster','v1' FROM generate_series(1,100) i
            """).update();
        jdbc.sql("""
            INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
            SELECT '001',source_id,'001',repeat('a',64),1,repeat('b',64),1,'CLEAR',repeat('d',64)
            FROM migration_source WHERE source_id LIKE 'item%'
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,final_result,status,account_id)
            SELECT source_id,'001','batch','001',source_id,input_hash,'LINKED','LINKED','REGISTERED','pending'
            FROM migration_match WHERE source_id LIKE 'item%'
            """).update();
        end();
        var ids = jdbc.sql("SELECT request_id FROM migration_request WHERE tenant_id='001' ORDER BY request_id")
                .query(String.class)
                .list();
        submit("full", body(1, ids.toArray(String[]::new)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receivedCount").value("101"))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains(ids.toArray())))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        submit("empty", body(2)).andExpect(status().isOk());
        submit("full", body(1, ids.reversed().toArray(String[]::new)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains(ids.toArray())))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        assertThat(latest()).isEqualTo(new ReadHandoverProofs.Guidance(2, "0", true));
    }

    private void activateCitizen() {
        jdbc.sql("UPDATE tenant_followup SET ended_at=NULL,service_opened_at=now()-interval '1 day'")
                .update();
        jdbc.sql("""
            UPDATE account SET status='ACTIVE',login_id='firstuser',password_hash='$argon2id$v=19$fixture',
                joined_at=clock_timestamp() WHERE account_id='pending'
            """).update();
    }

    @Test
    @DisplayName("F-ACC-23 P1 정상 회원의 토큰 갱신과 명단 검증은 계정 잠금을 두고 기다리지 않는다")
    void activeAccountDoesNotBlockGuidance() throws Exception {
        activateCitizen();
        end();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var submitted = tx.execute(ignored -> {
                // SessionLookup.current와 같이 정상 회원의 계정 행을 잠근 채 명단을 접수한다.
                jdbc.sql("SELECT account_id FROM account WHERE account_id='pending' AND status='ACTIVE' FOR UPDATE")
                        .query(String.class)
                        .single();
                var call = pool.submit(() -> submit("active-lock", body(1, "001")));
                org.awaitility.Awaitility.await()
                        .pollInSameThread()
                        .atMost(15, TimeUnit.SECONDS)
                        .until(() -> call.isDone()
                                || jdbc.sql("""
                            SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted
                                AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                            """).query(Boolean.class).single());
                assertThat(call.isDone()).as("정상 계정 잠금이 풀리기 전에 명단 검증이 끝나야 한다").isTrue();
                return call;
            });
            submitted
                    .get(15, TimeUnit.SECONDS)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.isVerified").value(true));
        }
        assertThat(count("migration_request WHERE status='REGISTERED'")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-ACC-29 P2 API-ACC-78로 파기한 뒤에도 같은 원천·검사 판·자료 참조인 중복 접수만 CLOSED로 인수한다")
    void handoverAfterGuidancePurge() throws Exception {
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE source_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version)
            VALUES ('different','001','ORG','legacy','different','DONE','2')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('dup','001','batch','001','001',repeat('a',64),'WAITING'),
                   ('badRef','001','batch','001','001',repeat('b',64),'WAITING'),
                   ('otherCheck','001','batch','001','different',repeat('a',64),'WAITING')
            """).update();
        submit("close", body(1, "001")).andExpect(status().isOk());
        mvc.perform(request("002", "close", body(1))).andExpect(status().isOk());
        assertThat(count("account")).isZero();
        assertThat(count("migration_match")).isZero();
        var items = List.of("001", "dup", "badRef", "otherCheck").stream()
                .map(id -> new TakeOverMigration.Item(id, "2026-12-28T09:00:00+09:00", "NO_RESPONSE"))
                .toList();
        var command = new TakeOverMigration.Command("ORG", "batch", items);
        var initial = handover.execute("001", command);
        assertThat(initial.items())
                .extracting(TakeOverMigration.Reply::storedResult)
                .containsExactly("CLOSED", "CLOSED", "HELD", "HELD");
        assertThat(handover.execute("001", command)).isEqualTo(initial);
        submit("closed", body(2, "dup"))
                .andExpect(jsonPath("$.data.accountRequestIds").value(org.hamcrest.Matchers.contains("dup")))
                .andExpect(jsonPath("$.data.isVerified").value(true));
        submit("unproven", body(3, "badRef", "otherCheck"))
                .andExpect(jsonPath("$.data.accountRequestIds").isEmpty())
                .andExpect(jsonPath("$.data.isVerified").value(false));
        assertThat(handover.execute("001", command)).isEqualTo(initial);
        assertThat(count("migration_request WHERE status='RECEIVED' AND account_id IS NULL AND source_id IS NULL"))
                .isEqualTo(3);
    }
}
