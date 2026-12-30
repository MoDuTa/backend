package com.moduta.account.application.signup;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;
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

/** F-ACC-29 이관 회원 일괄 등록 P3·E7. 실제 인수 증빙 뷰와 안내 명단 함수로 확인한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Sql("/sql/migration/registrations.sql")
class ReadHandoverProofsIntegrationTest {
    private static final String URL = "/internal/account/migrations/handover-proofs";
    private static final String TRACE = "0193d4e7-1da0-7fa4-a501-f4c7b1632976";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    ReadHandoverProofs proofs;

    @Autowired
    TransactionTemplate tx;

    @BeforeEach
    void end() {
        jdbc.sql("UPDATE tenant_followup SET applied_no=17,latest_no=19,ended_at=now()")
                .update();
    }

    private MockHttpServletRequestBuilder request(String tenant) {
        return get(URL).with(fromService(TENANT).tenant(new TenantId(tenant))).header("X-Request-ID", TRACE);
    }

    private ResultActions read(String tenant) throws Exception {
        return mvc.perform(request(tenant).param("endAppliedNo", "17"));
    }

    private void mismatch(ResultActions result) throws Exception {
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACC_MIGRATION_SCOPE_MISMATCH"));
    }

    @Test
    @DisplayName("API-ACC-77 인증된 Tenant만 지자체와 UUIDv7 요청 번호를 지정해 조회한다")
    void caller() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(fromService(INTEGRATION, new TenantId("001")))
                        .header("X-Request-ID", TRACE)
                        .param("endAppliedNo", "17"))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(fromService(TENANT).tenant(new TenantId("001")))
                        .header("X-Request-ID", "bad")
                        .param("endAppliedNo", "17"))
                .andExpect(status().isBadRequest());
        mismatch(mvc.perform(
                get(URL).with(fromService(TENANT)).header("X-Request-ID", TRACE).param("endAppliedNo", "17")));
    }

    @Test
    @DisplayName("F-ACC-29 E7 미반영·미상 지자체와 실제 종료 번호 누락·불명·최신 변경 번호를 구별한다")
    void endNumber() throws Exception {
        jdbc.sql("UPDATE tenant_followup SET ended_at=null WHERE tenant_id='002'")
                .update();
        read("002")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACC_TENANT_NOT_ENDED"));
        mismatch(read("003"));
        mismatch(mvc.perform(request("001")));
        mismatch(mvc.perform(request("001").param("endAppliedNo", "17", "19")));
        for (String no : new String[] {"0", "19", "-1", "1.7", "9007199254740992", "12345678901234567890"})
            mismatch(mvc.perform(request("001").param("endAppliedNo", no)));
    }

    @Test
    @DisplayName("F-ACC-29 E7 기관이나 검사만 남은 범위와 다른 종료 건의 명단을 빈 결과로 숨기지 않는다")
    void incomplete() throws Exception {
        jdbc.sql(
                        "INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed,ended_at) VALUES ('003',17,17,true,now())")
                .update();
        read("003")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scopes").isEmpty());
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('003','ORG')")
                .update();
        mismatch(read("003"));
        jdbc.sql("UPDATE migration_check SET migration_id='absent' WHERE tenant_id='001'")
                .update();
        mismatch(read("001"));
        jdbc.sql("UPDATE tenant_followup SET applied_no=18 WHERE tenant_id='002'")
                .update();
        assertThat(jdbc.sql("SELECT accept_guidance('002','ORG','batch',18,1,0,ARRAY[]::text[])")
                        .query(String.class)
                        .single())
                .isEqualTo("VERIFIED");
        jdbc.sql("UPDATE tenant_followup SET applied_no=17 WHERE tenant_id='002'")
                .update();
        mismatch(read("002"));
    }

    private void take(String request, String result) {
        assertThat(jdbc.sql("""
            UPDATE migration_request SET handover_ref='H-'||request_id,stored_result=?,
                received_at='2026-12-28T09:00:00+09',last_checked_at=now(),unresolved_reason='NO_RESPONSE'
            WHERE request_id=?
            """).params(result, request).update()).isOne();
    }

    private void takeUnknown(int count) {
        jdbc.sql("""
            INSERT INTO migration_request(tenant_id,migration_id,request_id,first_result,status,handover_ref,
                    received_at,last_checked_at,unresolved_reason,stored_result)
            SELECT '001','batch','new-'||i,'UNKNOWN','RECEIVED','ref-'||i,now(),now(),'NO_RESPONSE','NONE'
            FROM generate_series(1,?) i
            """).param(count).update();
    }

    @Test
    @DisplayName("API-ACC-77 다중 기관과 같은 기관의 다른 이관은 0건도 남기고 타 지역과 미인수 요청은 제외한다")
    void scopes() throws Exception {
        jdbc.sql("INSERT INTO migration_agency(tenant_id,legacy_org_id) VALUES ('001','OTHER')")
                .update();
        jdbc.sql("""
            INSERT INTO migration_scope(tenant_id,legacy_org_id,migration_id)
            VALUES ('001','ORG','second'),('001','OTHER','third')
            """).update();
        take("002", "LINKED");
        takeUnknown(101);
        read("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.endAppliedNo").value(17))
                .andExpect(jsonPath("$.data.scopes.length()").value(3))
                .andExpect(jsonPath("$.data.scopes[0].migrationRef").value("batch"))
                .andExpect(jsonPath("$.data.scopes[0].totalCount").value("101"))
                .andExpect(jsonPath("$.data.scopes[0].items.length()").value(101))
                .andExpect(jsonPath("$.data.scopes[0].guidance").hasJsonPath())
                .andExpect(jsonPath("$.data.scopes[0].guidance").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.scopes[1].migrationRef").value("second"))
                .andExpect(jsonPath("$.data.scopes[1].totalCount").value("0"))
                .andExpect(jsonPath("$.data.scopes[1].items").isEmpty())
                .andExpect(jsonPath("$.data.scopes[2].legacyOrgId").value("OTHER"))
                .andExpect(jsonPath("$.data.scopes[2].items").isEmpty());
        read("002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scopes[0].totalCount").value("1"))
                .andExpect(
                        jsonPath("$.data.scopes[0].items[0].accountRequestId").value("002"))
                .andExpect(jsonPath("$.data.scopes[0].items[0].isTakenOver").value(true))
                .andExpect(jsonPath("$.data.scopes[0].items[0].handoverRef").value("H-002"))
                .andExpect(jsonPath("$.data.scopes[0].items[0].storedResult").value("LINKED"))
                .andExpect(jsonPath("$.data.scopes[0].items[0].receivedAt").isString())
                .andExpect(jsonPath("$.data.scopes[0].items[0].accountId").doesNotHaveJsonPath());
    }

    private void guidance(String sql, String status, long version, String count, boolean verified) throws Exception {
        assertThat(jdbc.sql(sql).query(String.class).single()).isEqualTo(status);
        read("001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scopes[0].totalCount").value("0"))
                .andExpect(jsonPath("$.data.scopes[0].guidance.listVersion").value((int) version))
                .andExpect(jsonPath("$.data.scopes[0].guidance.totalCount").value(count))
                .andExpect(jsonPath("$.data.scopes[0].guidance.isVerified").value(verified));
    }

    @Test
    @DisplayName("D-ACC-56 검증 0건·충돌·대기·교체·지연 도착은 인수 건수와 별개로 최신 명단만 반영한다")
    void guidanceVersions() throws Exception {
        String empty = "SELECT accept_guidance('001','ORG','batch',17,1,0,ARRAY[]::text[])";
        guidance(empty, "VERIFIED", 1, "0", true);
        guidance("SELECT accept_guidance('001','ORG','batch',17,1,1,ARRAY['001'])", "CONFLICT", 1, "1", false);
        guidance("SELECT accept_guidance('001','ORG','batch',17,2,2,ARRAY['001','missing'])", "PENDING", 2, "2", false);
        guidance("SELECT accept_guidance('001','ORG','batch',17,3,1,ARRAY['001'])", "VERIFIED", 3, "1", true);
        guidance(empty, "STALE", 3, "1", true);
    }

    @Test
    @DisplayName("F-ACC-29 P3 최초 인수 7종은 등록 상태 변경 뒤에도 고정되고 재조회로 등록·인수·발행하지 않는다")
    void snapshots() {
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
        jdbc.sql("""
            INSERT INTO migration_request(request_id,tenant_id,migration_id,first_result,status,closed_at)
            VALUES ('held','001','batch','HELD','HELD',null),('closed','001','batch','HELD','CLOSED',now())
            """).update();
        jdbc.sql("UPDATE migration_match SET member_ref_hash=repeat('a',64) WHERE source_id='001'")
                .update();
        jdbc.sql("""
            INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
            VALUES ('reject','001','batch','001','001',repeat('a',64),'REJECTED')
            """).update();
        jdbc.sql("""
            INSERT INTO migration_request(tenant_id,migration_id,request_id,first_result,status,handover_ref,
                    received_at,last_checked_at,unresolved_reason,stored_result)
            VALUES ('001','batch','reject','REJECTED','RECEIVED','H-reject',now(),now(),'HELD','REJECTED')
            """).update();
        take("001", "CREATED");
        take("002", "LINKED");
        take("held", "HELD");
        take("closed", "CLOSED");
        take("wait", "WAITING");
        takeUnknown(1);
        jdbc.sql("UPDATE migration_request SET status='CLOSED',closed_at=now() WHERE request_id='wait'")
                .update();
        var before = state();
        var result = proofs.execute("001", 17);
        var items = result.scopes().getFirst().items();
        assertThat(items)
                .extracting(ReadHandoverProofs.Item::storedResult)
                .containsExactlyInAnyOrder("CREATED", "HELD", "CLOSED", "WAITING", "NONE", "REJECTED");
        assertThat(items)
                .contains(new ReadHandoverProofs.Item(
                        "wait", true, "H-wait", Instant.parse("2026-12-28T00:00:00Z"), "WAITING"));
        assertThat(proofs.execute("002", 17)
                        .scopes()
                        .getFirst()
                        .items()
                        .getFirst()
                        .storedResult())
                .isEqualTo("LINKED");
        assertThat(proofs.execute("001", 17)).isEqualTo(result);
        assertThat(state()).isEqualTo(before);
    }

    @Test
    @DisplayName("API-ACC-63·77 등록 유무가 다른 두 요청의 실제 인수 응답과 철거 전 증빙이 일치한다")
    void readBackAfterHandover(@Autowired TakeOverMigration handover) {
        String checkedAt = "2026-12-28T09:00:00+09:00";
        var command = new TakeOverMigration.Command(
                "ORG",
                "batch",
                List.of(
                        new TakeOverMigration.Item("001", checkedAt, "NO_RESPONSE"),
                        new TakeOverMigration.Item("no-record", checkedAt, "NO_RESPONSE")));
        var receipts = handover.execute("001", command).items();
        var scope = proofs.execute("001", 17).scopes().getFirst();

        assertThat(scope.totalCount()).isEqualTo("2");
        assertThat(receipts).extracting(TakeOverMigration.Reply::storedResult).containsExactly("CREATED", "NONE");
        assertThat(scope.items())
                .containsExactlyInAnyOrderElementsOf(receipts.stream()
                        .map(row -> new ReadHandoverProofs.Item(
                                row.accountRequestId(),
                                row.isTakenOver(),
                                row.handoverRef(),
                                row.receivedAt(),
                                row.storedResult()))
                        .toList());
    }

    private String state() {
        return jdbc.sql("""
            SELECT json_build_array((SELECT count(*) FROM account),(SELECT count(*) FROM outbox_event),
                       (SELECT json_agg(r ORDER BY r.request_id) FROM migration_request r))::text
            """).query(String.class).single();
    }

    @Test
    @DisplayName("F-ACC-29 P3 종료 확인 뒤 인수가 커밋돼도 같은 시점의 증빙과 건수를 읽고 다음 조회부터 반영한다")
    @Timeout(30)
    void concurrentHandover() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var read = tx.execute(status -> {
                // 첫 조회가 tenant_followup을 읽고 다음 범위 검사에서 기다릴 때 인수를 확정한다.
                jdbc.sql("LOCK TABLE migration_agency IN ACCESS EXCLUSIVE MODE").update();
                var pending = pool.submit(() -> proofs.execute("001", 17));
                org.awaitility.Awaitility.await()
                        .atMost(10, TimeUnit.SECONDS)
                        .until(() -> jdbc.sql("""
                            SELECT EXISTS (SELECT FROM pg_locks WHERE relation='migration_agency'::regclass
                                AND mode='AccessShareLock' AND NOT granted)
                            """).query(Boolean.class).single());
                takeUnknown(2);
                return pending;
            });
            var before = read.get(10, TimeUnit.SECONDS).scopes().getFirst();
            assertThat(before.totalCount()).isEqualTo("0");
            assertThat(before.items()).isEmpty();
            var after = proofs.execute("001", 17).scopes().getFirst();
            assertThat(after.totalCount()).isEqualTo("2");
            assertThat(after.items())
                    .extracting(ReadHandoverProofs.Item::accountRequestId)
                    .containsExactly("new-1", "new-2");
        }
    }
}
