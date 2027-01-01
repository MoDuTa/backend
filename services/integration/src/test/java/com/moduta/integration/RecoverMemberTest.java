package com.moduta.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.*;
import com.moduta.integration.infra.MigrationAccountClient;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@SpringBootTest(
        properties = {
            "moduta.migration.organization-name.ORG=Seoul",
            "moduta.migration.progress-contact.ORG=120",
            "moduta.migration.progress-until.ORG=2099-01-01T00:00:00Z",
            "moduta.migration.guidance-expiry.ORG=2099-01-01T00:00:00Z",
            "moduta.migration.guidance-renewal.ORG.roster.5.2=2099-01-01T00:00:00Z"
        })
@org.springframework.context.annotation.Import(RecoverMemberTest.LockConfig.class)
class RecoverMemberTest {
    @Autowired
    JdbcClient db;

    @Autowired
    RecoverMember recover;

    @Autowired
    WaitingChecks waiting;

    @Autowired
    ConfirmWithdrawal withdraw;

    @Autowired
    JsonMapper json;

    @MockitoBean
    MigrationAccountClient client;

    @BeforeEach
    void setup(org.junit.jupiter.api.TestInfo info) {
        db.sql("""
 insert into tenant_state(status,decision_flags,applied_no,applied_at,change_no,migration_scope,scope_ref,scope_org_ids,scope_confirmed_at)
 values('READY','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now())
 """).update();
        var f = new MigrationFixtures(db);
        f.source();
        f.roster();
        db.sql("insert into member_origin(origin_id,source_system_id,legacy_member_id) values('o','SOURCE','001')")
                .update();
        f.member("m", "roster", "o");
        if (info.getTestMethod().orElseThrow().getName().equals("lateRegistration")) return;
        if (info.getTestMethod().orElseThrow().getName().equals("conflictingHistory")) {
            f.batch("other", "roster", "FINAL");
            f.member("otherMember", "other", "o");
            db.sql(
                            "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,finalized_at) values('older','otherMember','o','ACCOUNT',repeat('b',64),'ENDED',now()-interval '1 hour',1,'older',now(),now())")
                    .update();
        }
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at) values('r','m','o','ACCOUNT',repeat('a',64),'STORED',now(),1,'initial',now(),'WAITING',now())")
                .update();
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('f','roster','ORG','config','MEMBER','members',repeat('a',64),1)")
                .update();
        db.sql("""
 insert into temporary_record(record_id,file_id,line_no,member_id,request_id,account_ref,request_data)
 values('t','f',2,'m','r','ref','[{"migrationRef":"roster","serviceName":"service","legacyOrgId":"ORG","sourceVersion":"roster","closureRef":"closure","closureConfirmedAt":"2026-01-01T00:00:00Z"},{"accountRequestId":"r","sourceSystemId":"SOURCE","legacyMemberId":"001","memberDataRef":"ref"}]')
 """).update();
    }

    private void opened() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '3 years 1 day'")
                .update();
    }

    private JsonNode response(String status, String reason) {
        var root = json.createObjectNode();
        root.putObject("data")
                .putArray("members")
                .addObject()
                .put("accountRequestId", "r")
                .put("sourceSystemId", "SOURCE")
                .put("legacyMemberId", "001")
                .put("result", status)
                .put("reason", reason);
        return root;
    }

    private int remaining() {
        return db.sql("select count(*) from temporary_record")
                .query(Integer.class)
                .single();
    }

    @Test
    @DisplayName("F-ITG-15 기한 전 무호출, 무응답·보류 시 유지, 기한 종료 확인 직후 한 번만 파기")
    void expiry() {
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.PRESERVED);
        verifyNoInteractions(client);
        opened();
        when(client.members(anyString(), any()))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenReturn(response("HELD", "PASS_REQUIRED"))
                .thenReturn(response("CLOSED", "MIGRATION_CLOSED"));
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(remaining()).isOne();
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.EXPIRED);
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.PRESERVED);
        assertThat(remaining()).isZero();
        verify(client, never()).close(any());
    }

    @Test
    @DisplayName("F-ITG-15 응답 대기 중 회원 연결이 확정되면 늦은 만료 응답은 무시한다")
    void race() {
        opened();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            db.sql(
                            "update member_origin set user_id='linked',is_first_login_pending=false,first_login_completed_at=now()-interval '2 days'")
                    .update();
            return response("CLOSED", "MIGRATION_CLOSED");
        });
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.PRESERVED);
        assertThat(remaining()).isOne();
    }

    @Test
    @DisplayName("F-ITG-15 본인 조회에서 원래 요청과 새 묶음 키로 누락된 연결을 복구한다")
    void lookup() {
        when(client.requests("user"))
                .thenReturn(json.readTree(
                        "{\"data\":{\"tenantId\":\"001\",\"userId\":\"user\",\"accountRequestIds\":[\"r\",\"r\"]}}"));
        when(client.members(anyString(), any())).thenAnswer(i -> {
            String key = i.getArgument(0);
            JsonNode body = i.getArgument(1);
            assertThat(key).isNotEqualTo("initial");
            assertThat(body.path("members").path(0).path("memberDataRef").asString())
                    .isEqualTo("ref");
            return json.readTree(
                    "{\"data\":{\"members\":[{\"accountRequestId\":\"r\",\"sourceSystemId\":\"SOURCE\",\"legacyMemberId\":\"001\",\"result\":\"LINKED\",\"userId\":\"user\",\"isFirstLoginPending\":false,\"firstLoginCompletedAt\":\"2026-12-01T00:00:00Z\"}]}}");
        });
        recover.executeForUser("user");
        verify(client).members(anyString(), any());
        assertThat(db.sql("select user_id from member_origin")
                        .query(String.class)
                        .single())
                .isEqualTo("user");
    }

    @Test
    @DisplayName("F-ITG-15 회원번호가 아직 없는 탈퇴 통지의 요청 번호를 대조하고 중복 종료하지 않는다")
    void withdrawal() {
        var notice = json.readTree(
                "{\"userId\":\"user\",\"withdrawalRequestId\":\"w\",\"confirmedAt\":\"2026-12-01T00:00:00Z\",\"accountRequestIds\":[\"r\"]}");
        withdraw.execute(notice);
        withdraw.execute(notice);
        assertThat(db.sql("select end_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("WITHDRAWN");
        assertThat(remaining()).isZero();
        assertThat(db.sql("select count(*) from withdrawal_notice")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-15 파기 대조에서 최초 요청이 다른 보류는 반영하지 않고 일치한 가입 보류만 유지한다")
    void mismatchBeforePurge() {
        opened();
        var reply = response("HELD", "BIRTH_DATE_MISMATCH");
        var row = (tools.jackson.databind.node.ObjectNode)
                reply.path("data").path("members").path(0);
        row.put("firstRequestId", "different");
        when(client.members(anyString(), any())).thenReturn(reply);
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(db.sql("select count(*) from migration_member where status='HELD'")
                        .query(Integer.class)
                        .single())
                .isZero();
        row.put("firstRequestId", "r");
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_BIRTH_DATE_MISMATCH");
        assertThat(remaining()).isOne();
    }

    @Autowired
    RunTenantFollowups followups;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"ITG_NAME_MISMATCH", "ITG_BIRTH_DATE_MISMATCH", "WAITING"})
    @DisplayName("F-ITG-15 운영 종료에서 미연결 가입 대기와 불일치 보류는 안내 없이 한 번만 닫는다")
    void ended(String reason) {
        if (reason.equals("WAITING"))
            db.sql("update member_origin set is_first_login_pending=true").update();
        if (reason.equals("WAITING"))
            db.sql("update migration_member set status='KEEPING'").update();
        else
            db.sql("update migration_member set status='HELD',hold_reason=?")
                    .param(reason)
                    .update();
        db.sql("update tenant_state set status='ENDED',applied_no=2,change_no=2")
                .update();
        db.sql("insert into tenant_followup(applied_no,task) values(2,'PURGE_MEMBER_BODIES')")
                .update();
        followups.execute();
        followups.execute();
        assertThat(remaining()).isZero();
        assertThat(db.sql(
                                "select count(distinct origin_id) from migration_member where end_reason='TENANT_ENDED' and status='ENDED'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("select count(*) from guidance_member")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(db.sql("select count(*) from transfer_request where account_result='WAITING' and status='STORED'")
                        .query(Integer.class)
                        .single())
                .isOne();
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("F-ITG-15 미연결 가입 대기는 하루 뒤 고정 그룹으로 대조하고 재기동 중복과 만료 후 재호출을 막는다")
    void dailyGroup() {
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        db.sql("update member_origin set is_first_login_pending=true").update();
        assertThat(waiting.dueWaiting(day)).isEmpty();
        db.sql(
                        "update transfer_request set first_sent_at=now()-interval '10 days',responded_at=now()-interval '10 days',account_received_at=now()-interval '10 days',finalized_at=now()")
                .update();
        assertThat(waiting.dueWaiting(day)).containsExactly("r");
        when(client.members(anyString(), any())).thenAnswer(i -> {
            assertThat(waiting.dueWaiting(day)).isEmpty();
            waiting.execute(day);
            return response("HELD", "SOURCE_UNAVAILABLE");
        });
        waiting.execute(day);
        verify(client).members(anyString(), any());
        assertThat(waiting.dueWaiting(day)).isEmpty();
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("KEEPING");
        db.sql("update transfer_request set waiting_checked_at=now()-interval '8 days'")
                .update();
        assertThat(waiting.dueWaiting(day)).containsExactly("r");
        opened();
        assertThat(waiting.dueWaiting(day)).isEmpty();
        waiting.execute(day);
        verifyNoMoreInteractions(client);
    }

    @Autowired
    EndPendingMembers pending;

    @Test
    @DisplayName("F-ITG-15 연결된 첫 로그인 대기 회원은 종료 전에 안내 명단에 등록하고 범위마다 한 번 집계한다")
    void connectedEnd() {
        db.sql("update member_origin set user_id='linked',is_first_login_pending=true")
                .update();
        db.sql("update transfer_request set account_result='CREATED',result_ref='linked'")
                .update();
        db.sql("update tenant_state set status='ENDED',applied_no=2,change_no=2")
                .update();
        db.sql("insert into tenant_followup(applied_no,task) values(2,'PURGE_MEMBER_BODIES')")
                .update();
        followups.execute();
        followups.execute();
        assertThat(remaining()).isZero();
        assertThat(pending.count("ORG", "roster")).isOne();
        assertThat(db.sql("select total_count from guidance_list")
                        .query(Long.class)
                        .single())
                .isOne();
        assertThat(db.sql("select account_request_id from guidance_member")
                        .query(String.class)
                        .single())
                .isEqualTo("r");
        verifyNoInteractions(client);
    }

    private final java.time.LocalDate day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));

    private void seed(int count) {
        seed(count, day);
    }

    private void seed(int count, java.time.LocalDate group) {
        db.sql("""
 insert into member_origin(origin_id,source_system_id,legacy_member_id,is_first_login_pending)
 select 'x'||n,'SOURCE','x'||n,true from generate_series(1,20000) n
 where mod(mod(hashtext('x'||n)::bigint,7)+7,7)=mod(cast(? as date)-date '1970-01-01',7) limit ?
 """).params(group, count).update();
        db.sql(
                        "insert into migration_member(member_id,migration_id,origin_id,status) select origin_id,'roster',origin_id,'KEEPING' from member_origin where origin_id like 'x%' and origin_id not in (select origin_id from migration_member)")
                .update();
        db.sql("""
 insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at)
 select member_id,member_id,origin_id,'ACCOUNT',repeat('a',64),'STORED',now()-interval '10 days',1,'initial',now()-interval '10 days','WAITING',now()-interval '10 days' from migration_member where member_id like 'x%' and member_id not in (select member_id from temporary_record where member_id is not null)
 """).update();
        db.sql("""
 insert into temporary_record(record_id,file_id,line_no,member_id,request_id,account_ref,request_data)
 select member_id,'f',row_number() over()+(select max(line_no) from temporary_record),member_id,member_id,member_id,jsonb_build_array((select request_data->0 from temporary_record where record_id='t'),
 jsonb_build_object('accountRequestId',member_id,'sourceSystemId','SOURCE','legacyMemberId',member_id,'memberDataRef',member_id))
 from migration_member where member_id like 'x%' and member_id not in (select member_id from temporary_record where member_id is not null)
 """).update();
    }

    private JsonNode replies(JsonNode body) {
        var root = json.createObjectNode();
        var rows = root.putObject("data").putArray("members");
        for (var m : body.path("members")) {
            var id = m.path("accountRequestId").asString();
            rows.insertObject(0)
                    .put("accountRequestId", id)
                    .put("legacyMemberId", id)
                    .put("sourceSystemId", "SOURCE")
                    .put("result", "WAITING")
                    .put("isFirstLoginPending", true);
        }
        return root;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {500, 501})
    void batchLimit(int count) throws Exception {
        seed(count);
        var keys = new java.util.HashSet<String>();
        var sizes = new java.util.ArrayList<Integer>();
        var seen = new java.util.HashSet<String>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            assertThat(
                            org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                    .isFalse();
            assertThat(keys.add(i.getArgument(0))).isTrue();
            JsonNode body = i.getArgument(1);
            sizes.add(body.path("members").size());
            for (var m : body.path("members"))
                assertThat(seen.add(m.path("accountRequestId").asString())).isTrue();
            if (count == 500) {
                try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                    pool.submit(() -> waiting.execute(day)).get(10, java.util.concurrent.TimeUnit.SECONDS);
                }
            }
            return replies(body);
        });
        waiting.execute(day);
        assertThat(sizes).isEqualTo(count == 500 ? java.util.List.of(500) : java.util.List.of(500, 1));
        assertThat(seen).hasSize(count);
        assertThat(waiting.dueWaiting(day)).isEmpty();
    }

    @Test
    @DisplayName("F-ITG-15 partialResults")
    void partialResults() {
        seed(8);
        var ids = waiting.dueWaiting(day);
        when(client.members(anyString(), any())).thenAnswer(i -> {
            var result = replies(i.getArgument(1));
            var rows =
                    (tools.jackson.databind.node.ArrayNode) result.path("data").path("members");
            rows.remove(7);
            rows.add(rows.path(6));
            ((tools.jackson.databind.node.ObjectNode) rows.path(5)).put("legacyMemberId", "other");
            for (int k = 0; k < 5; k++) {
                var row = (tools.jackson.databind.node.ObjectNode) rows.path(k);
                row.put("result", "LINKED")
                        .put("userId", "u" + row.path("accountRequestId").asString())
                        .put("isFirstLoginPending", false)
                        .put("firstLoginCompletedAt", k == 4 ? "bad" : "2026-12-01T00:00:00Z");
            }
            db.sql(
                            "update member_origin set user_id='winner',is_first_login_pending=false,first_login_completed_at=now() where origin_id=?")
                    .param(ids.get(4))
                    .update();
            db.sql("update migration_member set status='HELD',hold_reason='ITG_PASS_REQUIRED' where member_id=?")
                    .param(ids.get(5))
                    .update();
            withdraw.execute(json.readTree(
                    "{\"userId\":\"withdrawn\",\"withdrawalRequestId\":\"w\",\"confirmedAt\":\"2026-12-01T00:00:00Z\",\"accountRequestIds\":[\""
                            + ids.get(6) + "\"]}"));
            return result;
        });
        waiting.execute(day);
        assertThat(waiting.dueWaiting(day)).containsExactlyElementsOf(ids.subList(0, 4));
        assertThat(db.sql("select user_id from member_origin where user_id is not null and user_id<>'withdrawn'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("winner", "u" + ids.getLast());
    }

    @Test
    @DisplayName("F-ITG-15 isolationAndRetry")
    void isolationAndRetry() {
        seed(5);
        var ids = waiting.dueWaiting(day);
        db.sql(
                        "update temporary_record set request_data=jsonb_set(request_data,'{0,serviceName}',to_jsonb('other'::text)) where request_id=?")
                .param(ids.get(0))
                .update();
        db.sql(
                        "update temporary_record set request_data=jsonb_set(request_data,'{0,legacyOrgId}',to_jsonb('OTHER'::text)) where request_id=?")
                .param(ids.get(1))
                .update();
        db.sql(
                        "update temporary_record set request_data=jsonb_set(request_data,'{0,sourceVersion}',to_jsonb('old'::text)) where request_id=?")
                .param(ids.get(2))
                .update();
        db.sql(
                        "update temporary_record set request_data=jsonb_set(request_data,'{1,memberDataRef}',to_jsonb('s3://bucket/002/account/members'::text)),account_ref='s3://bucket/002/account/members' where request_id=?")
                .param(ids.get(3))
                .update();
        when(client.members(anyString(), any()))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"))
                .thenAnswer(i -> {
                    JsonNode body = i.getArgument(1);
                    assertThat(body.path("members").size()).isOne();
                    return replies(body);
                });
        waiting.execute(day);
        assertThat(db.sql("select count(*) from transfer_request where waiting_retry_at is not null")
                        .query(Integer.class)
                        .single())
                .isOne();
        var priorKey = db.sql("select batch_key from transfer_request where waiting_retry_at is not null")
                .query(String.class)
                .single();
        db.sql("update transfer_request set waiting_retry_at=now() where waiting_retry_at is not null")
                .update();
        assertThat(waiting.dueWaiting(day)).containsExactly(ids.getFirst());
        waiting.execute(day);
        assertThat(waiting.dueWaiting(day)).isEmpty();
        verify(client, times(3)).members(anyString(), any());
        verify(client, times(2)).members(eq(priorKey), any());
    }

    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    @net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock(defaultLockAtMostFor = "PT6H")
    static class LockConfig {
        @org.springframework.context.annotation.Bean
        net.javacrumbs.shedlock.core.LockProvider lockProvider(org.springframework.jdbc.core.JdbcTemplate jdbc) {
            return new net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider(
                    net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider.Configuration.builder()
                            .withJdbcTemplate(jdbc)
                            .usingDbTime()
                            .build());
        }
    }

    @Autowired
    com.moduta.integration.infra.MemberExpirySchedule schedule;

    @Test
    @DisplayName("F-ITG-15 catchUpAndScheduledRunShareRegionLock")
    void catchUpAndScheduledRunShareRegionLock() {
        seed(501);
        var sizes = new java.util.concurrent.CopyOnWriteArrayList<Integer>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            sizes.add(body.path("members").size());
            if (sizes.size() == 1) {
                try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                    pool.submit(schedule::execute).get(10, java.util.concurrent.TimeUnit.SECONDS);
                }
                assertThat(sizes).containsExactly(500);
            }
            return replies(body);
        });
        schedule.catchUp();
        assertThat(sizes).containsExactly(500, 1);
        verify(client, times(2)).members(anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-15 missingGroupFirst")
    void missingGroupFirst() {
        seed(1, day.minusDays(2));
        var missed = waiting.dueWaiting(day).getFirst();
        seed(1);
        var order = new java.util.ArrayList<String>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            assertThat(body.path("members").size()).isOne();
            order.add(body.path("members").path(0).path("accountRequestId").asString());
            return replies(body);
        });
        waiting.execute(day);
        waiting.execute(day);
        assertThat(order).hasSize(2).doesNotHaveDuplicates().startsWith(missed);
    }

    @Test
    @DisplayName("F-ITG-15 정상 계정 직접 연결의 응답 유실 복구")
    void directLink() {
        db.sql("update migration_member set status='REGISTERING'").update();
        when(client.requests("user"))
                .thenReturn(json.readTree(
                        "{\"data\":{\"tenantId\":\"001\",\"userId\":\"user\",\"accountRequestIds\":[\"r\"]}}"));
        var reply = response("LINKED", "");
        ((tools.jackson.databind.node.ObjectNode)
                        reply.path("data").path("members").path(0))
                .put("userId", "user")
                .put("isFirstLoginPending", false)
                .putNull("firstLoginCompletedAt");
        when(client.members(anyString(), any())).thenReturn(reply);
        recover.executeForUser("user");
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("KEEPING");
        assertThat(db.sql("select user_id from member_origin")
                        .query(String.class)
                        .single())
                .isEqualTo("user");
    }

    @Autowired
    RetentionNotice notices;

    @Test
    @DisplayName("D-ITG-51 1년 대상 보관 연수 전달 및 만료 보류 후 종료 대조")
    void oneYear() {
        var f = new MigrationFixtures(db);
        f.batch("final", "roster", "FINAL");
        f.member("fm", "final", "o");
        db.sql("update migration set status='VERIFIED' where migration_id='final'")
                .update();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '1 year 1 day'")
                .update();
        assertThat(db.sql(
                                "select expires_at=service_opened_at+interval '1 year' from temporary_record cross join tenant_state")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        var answer = response("CLOSED", "");
        var row = (tools.jackson.databind.node.ObjectNode)
                answer.path("data").path("members").path(0);
        row.put("closeType", "REQUEST_CLOSED")
                .put("closedAt", java.time.OffsetDateTime.now().toString());
        when(client.close(any())).thenReturn(response("HELD", "WITHDRAWING")).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            assertThat(body.path("members").path(0).path("closeReason").asString())
                    .isEqualTo("RETENTION_EXPIRED");
            return answer;
        });
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(remaining()).isOne();
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.EXPIRED);
        assertThat(remaining()).isZero();
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.PRESERVED);
        verify(client, times(2)).close(any());
    }

    @Test
    @DisplayName("D-ITG-51 지갑 회원은 3년 유지하고 대여만 1년 뒤 확인 후 파기")
    void walletRetention() {
        var f = new MigrationFixtures(db);
        f.batch("final", "roster", "FINAL");
        f.member("fm", "final", "o");
        db.sql("update member_origin set is_first_login_pending=true").update();
        for (String kind : java.util.List.of("WALLET", "RENTAL")) {
            db.sql(
                            "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values(?,'final','ORG','config',?,?,repeat('a',64),1)")
                    .params(kind, kind, kind)
                    .update();
            db.sql(
                            "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,wallet_unit,first_hash) values(?,'o',?,'ORG','SOURCE',?,case when ?='WALLET' then 'POINT' end,repeat('b',64))")
                    .params(kind, kind, kind, kind)
                    .update();
            db.sql(
                            "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values(?,?,2,'fm',?,'WAITING')")
                    .params(kind, kind, kind)
                    .update();
            db.sql(
                            "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) values(?,?,2,'fm',?,'{}')")
                    .params(kind, kind, kind)
                    .update();
        }
        db.sql("update migration set status='VERIFIED' where migration_id='final'")
                .update();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '1 year 1 day'")
                .update();
        assertThat(db.sql("select retention_years from migration_member where member_id='fm'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.PRESERVED);
        var answer = response("WAITING", "");
        ((tools.jackson.databind.node.ObjectNode)
                        answer.path("data").path("members").path(0))
                .put("isFirstLoginPending", true);
        when(client.members(anyString(), any())).thenReturn(answer);
        waiting.execute(day);
        assertThat(db.sql("select record_id from temporary_record")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder("t", "WALLET");
        verify(client, never()).close(any());
    }

    @Test
    void approvedRenewal() {
        db.sql(
                        "insert into guidance_list(legacy_org_id,migration_ref,end_applied_no,list_version,total_count,request_key,created_at,expires_at) values('ORG','roster',1,5,0,'old',now()-interval '2 days',now()-interval '1 day')")
                .update();
        db.sql(
                        "insert into guidance_member(legacy_org_id,migration_ref,list_version,account_request_id) values('ORG','roster',5,'r')")
                .update();
        connectedEnd();
        assertThat(db.sql("select list_version from guidance_list")
                        .query(Long.class)
                        .single())
                .isEqualTo(6L);
    }

    @Test
    void conflictingHistory() {

        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '4 years'")
                .update();
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.DEFERRED);
        assertThat(remaining()).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void restoreBeforeExpiry(boolean direct) {
        var f = new MigrationFixtures(db);
        f.batch("final", "roster", "FINAL");
        f.member("fm", "final", "o");
        db.sql("update migration set status='VERIFIED' where migration_id='final'")
                .update();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '1 year 1 day'")
                .update();
        when(client.close(any())).thenReturn(response("REJECTED", "NOT_FIRST_LOGIN_PENDING"));
        var reply = response("LINKED", "");
        var row = (tools.jackson.databind.node.ObjectNode)
                reply.path("data").path("members").path(0);
        row.put("userId", "user").put("isFirstLoginPending", false);
        if (!direct)
            row.put(
                    "firstLoginCompletedAt",
                    java.time.OffsetDateTime.now().minusDays(2).toString());
        when(client.members(anyString(), any())).thenReturn(reply);
        assertThat(recover.execute("o")).isEqualTo(RecoverMember.Result.LINKED);
        assertThat(remaining()).isOne();
    }

    @Test
    void retentionContract() {
        var f = new MigrationFixtures(db);
        f.batch("failed", "roster", "FINAL");
        db.sql(
                        "update migration set is_current=false,precheck_started_at=now(),precheck_failed_at=now() where migration_id='failed'")
                .update();
        f.batch("final", "failed", "FINAL");
        f.member("fm", "final", "o");
        db.sql(
                        "update migration set status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='final'")
                .update();
        when(client.retentions(any()))
                .thenAnswer(i -> {
                    JsonNode body = i.getArgument(0);
                    assertThat(body.path("migrationRef").asString()).isEqualTo("roster");
                    assertThat(body.path("previousId").asString()).isEqualTo("roster");
                    assertThat(body.path("finalId").asString()).isEqualTo("final");
                    var reply = response("APPLIED", "");
                    ((tools.jackson.databind.node.ObjectNode)
                                    reply.path("data").path("members").path(0))
                            .remove("reason");
                    ((tools.jackson.databind.node.ObjectNode)
                                    reply.path("data").path("members").path(0))
                            .put("finalId", "final")
                            .put("previousId", "roster")
                            .put("sourceVersion", "final")
                            .put("retentionYears", 1);
                    return reply;
                })
                .thenReturn(response("HELD", "UNKNOWN"));
        assertThat(notices.send("final")).isTrue();
        assertThat(notices.send("final")).isTrue();
        verify(client).retentions(any());
    }

    @Test
    @DisplayName("F-ITG-15 API-ACC-96 정정본에서 처음 등록한 회원은 등록 판부터 전달한다")
    void lateRegistration() {
        var f = new MigrationFixtures(db);
        f.batch("first", "roster", "FINAL");
        f.member("fm", "first", "o");
        db.sql(
                        "update migration set status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='first'")
                .update();
        db.sql("update migration set is_current=false where migration_id='first'")
                .update();
        f.batch("later", "first", "FINAL");
        f.member("lm", "later", "o");
        db.sql(
                        "update migration set status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='later'")
                .update();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at) values('r','lm','o','ACCOUNT',repeat('a',64),'STORED',now(),1,'initial',now(),'WAITING',now())")
                .update();
        when(client.retentions(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            assertThat(body.path("finalId").asString()).isEqualTo("later");
            assertThat(body.path("previousId").asString()).isEqualTo("first");
            var result = response("APPLIED", "");
            var row = (tools.jackson.databind.node.ObjectNode)
                    result.path("data").path("members").path(0);
            row.remove("reason");
            row.put("finalId", "later")
                    .put("previousId", "first")
                    .put("sourceVersion", "later")
                    .put("retentionYears", 1);
            return result;
        });
        assertThat(notices.send("later")).isTrue();
        assertThat(notices.send("later")).isTrue();
        verify(client).retentions(any());
    }

    @Test
    void missingVersion() {
        var f = new MigrationFixtures(db);
        f.batch("first", "roster", "FINAL");
        f.member("fm", "first", "o");
        db.sql("update migration set status='VERIFIED' where migration_id='first'")
                .update();
        db.sql(
                        "update migration set is_current=false,status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='first'")
                .update();
        f.batch("later", "first", "FINAL");
        f.member("lm", "later", "o");
        db.sql(
                        "update migration set status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='later'")
                .update();
        var sent = new java.util.ArrayList<String>();
        when(client.retentions(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            var id = body.path("finalId").asString();
            sent.add(id);
            if (sent.size() == 1) return response("HELD", "SOURCE_UNAVAILABLE");
            if (id.equals("later")) return response("REJECTED", "ALREADY_LINKED");
            var answer = response("APPLIED", "");
            var row = (tools.jackson.databind.node.ObjectNode)
                    answer.path("data").path("members").path(0);
            row.remove("reason");
            row.put("previousId", "roster")
                    .put("sourceVersion", id)
                    .put("finalId", id)
                    .put("retentionYears", 1);
            return answer;
        });
        assertThat(notices.send("later")).isFalse();
        assertThat(notices.send("later")).isTrue();
        notices.send("later");
        assertThat(sent).containsExactly("first", "first", "later");
    }

    @Test
    void independentRetentionBatches() {
        seed(100);
        var f = new MigrationFixtures(db);
        f.batch("final", "roster", "FINAL");
        db.sql("insert into member_origin(origin_id,source_system_id,legacy_member_id) values('late','SOURCE','late')")
                .update();
        db.sql(
                        "insert into migration_member(member_id,migration_id,origin_id,status) select 'f'||origin_id,'final',origin_id,'KEEPING' from member_origin")
                .update();
        db.sql(
                        "update migration set status='VERIFIED',precheck_started_at=now(),phone_checked_version=source_version,phone_checked_at=now() where migration_id='final'")
                .update();
        var sizes = new java.util.ArrayList<Integer>();
        when(client.retentions(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            sizes.add(body.path("members").size());
            var result = json.createObjectNode();
            var rows = result.putObject("data").putArray("members");
            for (var m : body.path("members")) {
                var reply = rows.insertObject(0)
                        .put("accountRequestId", m.path("accountRequestId").asString())
                        .put("legacyMemberId", m.path("legacyMemberId").asString())
                        .put("sourceSystemId", "SOURCE");
                if (m.path("accountRequestId").asString().equals("r") && sizes.size() == 1)
                    reply.put("result", "HELD").put("reason", "SOURCE_UNAVAILABLE");
                else
                    reply.put("result", "APPLIED")
                            .put("previousId", "roster")
                            .put("sourceVersion", "final")
                            .put("finalId", "final")
                            .put("retentionYears", 1);
            }
            return result;
        });
        assertThat(notices.send("final")).isFalse();
        assertThat(sizes).containsExactly(100, 1);
        assertThat(notices.send("final")).isTrue();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at) values('late','flate','late','ACCOUNT',repeat('a',64),'STORED',now(),1,'late',now(),'WAITING',now())")
                .update();
        assertThat(notices.send("final")).isTrue();
        assertThat(sizes).containsExactly(100, 1, 1, 1);
    }

    @Test
    @DisplayName("D-ITG-59 본인 조회 501건은 500명과 한 명으로 나누고 중복 번호는 한 번만 확인한다")
    void citizenBatches() {
        seed(501);
        var response = json.createObjectNode();
        var ids = response.putObject("data")
                .put("userId", "user")
                .put("tenantId", "001")
                .putArray("accountRequestIds");
        db.sql("select request_id from transfer_request where request_id like 'x%'")
                .query(String.class)
                .list()
                .forEach(ids::add);
        ids.add(ids.path(0).asString());
        when(client.requests("user")).thenReturn(response);
        var sizes = new java.util.ArrayList<Integer>();
        var keys = new java.util.HashSet<String>();
        when(client.members(anyString(), any()))
                .thenAnswer(i -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                                    .isActualTransactionActive())
                            .isFalse();
                    JsonNode body = i.getArgument(1);
                    sizes.add(body.path("members").size());
                    keys.add(i.getArgument(0));
                    return replies(body);
                });
        recover.executeForUser("user");
        assertThat(sizes).containsExactly(500, 1);
        assertThat(keys).hasSize(2);
        verify(client).requests("user");
    }

    @Test
    @DisplayName("D-ITG-59 뒤섞인 응답에서 누락·중복·다른 소유자를 제외하고 정상 회원만 연결한다")
    void partialLookup() {
        seed(5);
        var response = json.createObjectNode();
        var ids = response.putObject("data")
                .put("userId", "user")
                .put("tenantId", "001")
                .putArray("accountRequestIds");
        var requests = db.sql("select request_id from transfer_request where request_id like 'x%' order by request_id")
                .query(String.class)
                .list();
        requests.forEach(ids::add);
        when(client.requests("user")).thenReturn(response);
        var result = json.createObjectNode();
        var rows = result.putObject("data").putArray("members");
        for (int n : new int[] {4, 3, 2, 1, 1}) {
            var id = requests.get(n);
            rows.addObject()
                    .put("accountRequestId", id)
                    .put("sourceSystemId", "SOURCE")
                    .put("legacyMemberId", n == 2 ? "wrong" : id)
                    .put("result", "LINKED")
                    .put("userId", n == 3 ? "other" : "user")
                    .put("firstLoginCompletedAt", "2026-12-01T00:00:00Z")
                    .put("isFirstLoginPending", false);
        }
        when(client.members(anyString(), any())).thenReturn(result);
        recover.executeForUser("user");
        assertThat(db.sql("select origin_id from member_origin where user_id is not null")
                        .query(String.class)
                        .list())
                .containsExactly(requests.get(4));
    }

    @Autowired
    org.springframework.test.web.servlet.MockMvc mvc;

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder progress() {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/me/integration/migrations")
                .with(com.moduta.common.web.testing.TrustedRequests.fromGateway()
                        .tenant(new com.moduta.common.core.deployment.TenantId("001"))
                        .user(com.moduta.common.core.user.UserRole.CITIZEN, "user"));
    }

    @Test
    @DisplayName("API-ITG-07 누락 복구 뒤 빈 목록과 Account 장애에서도 저장된 내역 유지")
    void progressLookup() throws Exception {
        var list = json.createObjectNode();
        list.putObject("data")
                .put("userId", "user")
                .put("tenantId", "001")
                .putArray("accountRequestIds")
                .add("r");
        var empty = list.deepCopy();
        ((tools.jackson.databind.node.ObjectNode) empty.path("data")).putArray("accountRequestIds");
        when(client.requests("user"))
                .thenReturn(list)
                .thenReturn(empty)
                .thenThrow(com.moduta.common.core.error.RemoteCallException.noResponse(
                        "account", new java.io.IOException()));
        var result = response("LINKED", "");
        ((tools.jackson.databind.node.ObjectNode)
                        result.path("data").path("members").path(0))
                .put("userId", "user")
                .put("isFirstLoginPending", false)
                .putNull("firstLoginCompletedAt");
        when(client.members(anyString(), any())).thenReturn(result);
        for (int i = 0; i < 3; i++)
            mvc.perform(progress())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                            .isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                    "$.data[0].organizationName")
                            .value("Seoul"));
        verify(client, times(3)).requests("user");
        verify(client).members(anyString(), any());
    }

    @Test
    @DisplayName("API-ITG-07 다른 지역·회원 응답과 검색 조건은 연결 근거가 되지 않는다")
    void invalidLookup() throws Exception {
        var wrong = json.createObjectNode();
        wrong.putObject("data")
                .put("userId", "other")
                .put("tenantId", "002")
                .putArray("accountRequestIds")
                .add("r");
        when(client.requests("user")).thenReturn(wrong);
        mvc.perform(progress().param("userId", "other"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isBadRequest());
        mvc.perform(progress())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isNotFound());
        verify(client).requests("user");
        verify(client, never()).members(anyString(), any());
    }

    @Test
    @DisplayName("API-ITG-07 기존 연결이 있어도 누락을 확인하고 재조회 때 새 키로 재시도한다")
    void coexist() throws Exception {
        var f = new MigrationFixtures(db);
        f.origin("user", false);
        f.member("existing", "roster", "user");
        f.register("existing", "user", "LINKED");
        db.sql("update transfer_request set result_ref='user' where request_id='existing'")
                .update();
        var list = json.createObjectNode();
        list.putObject("data")
                .put("userId", "user")
                .put("tenantId", "001")
                .putArray("accountRequestIds")
                .add("existing")
                .add("r");
        when(client.requests("user")).thenReturn(list);
        var keys = new java.util.HashSet<String>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            keys.add(i.getArgument(0));
            JsonNode body = i.getArgument(1);
            assertThat(body.path("members").size()).isOne();
            assertThat(body.path("members").path(0).path("accountRequestId").asString())
                    .isEqualTo("r");
            if (keys.size() == 1) throw new org.springframework.web.client.ResourceAccessException("timeout");
            var result = response("LINKED", "");
            ((tools.jackson.databind.node.ObjectNode)
                            result.path("data").path("members").path(0))
                    .put("userId", "user")
                    .put("isFirstLoginPending", false)
                    .putNull("firstLoginCompletedAt");
            return result;
        });
        for (int n = 1; n <= 2; n++)
            mvc.perform(progress())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                            .isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                                    "$.data.length()")
                            .value(n));
        assertThat(keys).hasSize(2);
        verify(client, times(2)).requests("user");
    }

    @Test
    @DisplayName("D-ITG-59 기존 대기와 누락을 합치고 등록 헤더가 다른 요청은 별도 처리한다")
    void distinctHeaders() {
        seed(2);
        var ids = db.sql("select request_id from transfer_request where request_id like 'x%' order by request_id")
                .query(String.class)
                .list();
        db.sql("update member_origin set user_id='user',is_first_login_pending=true where origin_id='o'")
                .update();
        db.sql(
                        "update temporary_record set request_data=jsonb_set(request_data,'{0,serviceName}',to_jsonb('different'::text)) where request_id=?")
                .param(ids.getFirst())
                .update();
        var list = json.createObjectNode();
        var requests = list.putObject("data")
                .put("userId", "user")
                .put("tenantId", "001")
                .putArray("accountRequestIds");
        ids.forEach(requests::add);
        when(client.requests("user")).thenReturn(list);
        var sizes = new java.util.HashMap<String, Integer>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            sizes.put(body.path("serviceName").asString(), body.path("members").size());
            return replies(body);
        });
        recover.executeForUser("user");
        assertThat(sizes).containsEntry("service", 2).containsEntry("different", 1);
    }

    @Autowired
    com.moduta.integration.application.ReadMigrationProgress progressReader;

    @Test
    @DisplayName("F-ITG-09 API-ITG-07 다음 쪽도 첫 조회 15분 정각에 만료되고 새 조회는 가능하다")
    void progressCursorExpiry(
            @Autowired AssetPermission permission,
            @Autowired org.springframework.core.env.Environment env,
            @Autowired com.moduta.common.web.page.CursorCodec codec) {
        linkForProgress("user");
        linkForProgress("second");
        linkForProgress("third");
        var clock = com.moduta.common.core.testing.MovableClock.at("2027-01-01T00:00:00");
        com.moduta.common.persistence.DatabaseTime databaseTime = clock::instant;
        var reader = new ReadMigrationProgress(recover, db, permission, env, codec, databaseTime);
        var otherPod = new ReadMigrationProgress(recover, db, permission, env, codec, databaseTime);
        var first = reader.execute("user", "001", null, 1).page().nextCursor();
        for (var invalid : java.util.List.of(
                codec.encode("old\u0001key", "user", "001", 1),
                codec.encode(
                        new ReadMigrationProgress.Position("bad", clock.millis() + 1000),
                        "API-ITG-07",
                        "user",
                        "001",
                        1),
                codec.encode(
                        new ReadMigrationProgress.Position("a\u0001b", clock.millis() + 900001),
                        "API-ITG-07",
                        "user",
                        "001",
                        1))) {
            assertThatThrownBy(() -> reader.execute("user", "001", invalid, 1))
                    .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        }
        assertThatThrownBy(() -> reader.execute("other", "001", first, 1))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        assertThatThrownBy(() -> reader.execute("user", "001", first, 2))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        clock.advance(java.time.Duration.ofMillis(200));
        assertThat(otherPod.execute("user", "001", first, 1).page().nextCursor())
                .isNotNull();
        clock.advance(java.time.Duration.ofMinutes(15).minusMillis(201));
        var second = otherPod.execute("user", "001", first, 1).page().nextCursor();
        assertThat(reader.execute("user", "001", second, 1).data()).hasSize(1);
        clock.advance(java.time.Duration.ofMillis(1));
        for (var token : java.util.List.of(first, second)) {
            assertThatThrownBy(() -> reader.execute("user", "001", token, 1))
                    .hasMessage("목록을 처음부터 다시 조회해 주세요.")
                    .isInstanceOfSatisfying(
                            com.moduta.common.core.error.BusinessException.class,
                            ex -> assertThat(ex.getErrorCode())
                                    .isEqualTo(com.moduta.integration.domain.ProgressError.ITG_INVALID_CURSOR));
        }
        assertThat(reader.execute("user", "001", null, 1).page().nextCursor()).isNotNull();
    }

    private void linkForProgress(String origin) {
        var f = new MigrationFixtures(db);
        db.sql(
                        "insert into member_origin(origin_id,source_system_id,legacy_member_id,user_id,is_first_login_pending) values(?,'SOURCE',?,'user',false)")
                .params(origin, origin)
                .update();
        if (origin.equals("user")) f.batch("finalProgress", "roster", "FINAL");
        f.member(origin, "finalProgress", origin);
        f.register(origin, origin, "LINKED");
        db.sql("update transfer_request set result_ref='user' where request_id=?")
                .param(origin)
                .update();
        var list = json.createObjectNode();
        list.putObject("data").put("tenantId", "001").put("userId", "user").putArray("accountRequestIds");
        when(client.requests("user")).thenReturn(list);
    }

    @Test
    @DisplayName("API-ITG-07 같은 기관 전체 대조가 끝나야 완료 한 건을 표시한다")
    void wholeOrganization() {
        linkForProgress("user");
        linkForProgress("second");
        db.sql("update migration_member set status='COMPLETED',compared_at=now() where member_id='user'")
                .update();
        var page = progressReader.execute("user", "001", null, 20);
        assertThat(page.data()).hasSize(2).allMatch(i -> i.category().equals("ACCOUNT"));
        db.sql("update migration_member set status='COMPLETED',compared_at=now() where member_id='second'")
                .update();
        assertThat(progressReader.execute("user", "001", null, 20).data())
                .hasSize(1)
                .allMatch(i -> i.category().equals("OVERALL"));
    }

    @Test
    @DisplayName("API-ITG-07 불일치로 앞 항목이 빠져도 뒤 항목을 건너뛰지 않는다")
    void stableProgressCursor() {
        linkForProgress("user");
        linkForProgress("second");
        var first = progressReader.execute("user", "001", null, 1);
        var cursor = first.page().nextCursor();
        assertThat(cursor).isNotNull();
        var id = java.util.stream.Stream.of("user", "second")
                .min(java.util.Comparator.comparing(v -> com.moduta.integration.application.ReceiveAssets.digest(
                        v.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                .orElseThrow();
        db.sql("update migration_member set status='HELD',hold_reason='ITG_NAME_MISMATCH' where member_id=?")
                .param(id)
                .update();
        var next = progressReader.execute("user", "001", cursor, 1);
        assertThat(next.data()).hasSize(1);
        assertThat(next.page().nextCursor()).isNull();
        assertThat(progressReader.execute("user", "001", null, 20).data()).hasSize(1);
    }

    @Test
    @DisplayName("API-ITG-07 기한 경과 시 숨기고 운영 종료 시 409")
    void hiddenProgress() throws Exception {
        linkForProgress("user");
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '4 years'")
                .update();
        mvc.perform(progress())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isNotFound());
        db.sql("update tenant_state set status='ENDED'").update();
        mvc.perform(progress())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isConflict());
    }

    private void progressItem(String kind) {
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values(?,'finalProgress','ORG','config',?,?,repeat('a',64),1)")
                .params(kind, kind, kind)
                .update();
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash,wallet_unit) values('item','user',?,'ORG','SOURCE','item',repeat('b',64),case when ?='WALLET' then 'POINT' end)")
                .params(kind, kind)
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values('entry',?,2,'user','item','WAITING')")
                .param(kind)
                .update();
    }

    @Test
    @DisplayName("API-ITG-07 만료 미발급은 대조 완료 뒤에도 만료일과 함께 안내한다")
    void expiredPass() {
        linkForProgress("user");
        progressItem("PASS");
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '1 day'")
                .update();
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,responded_at,finalized_at,attempt_no,result_ref,pass_result,original_expires_at) values('pass','user','user','item','user','PASS',repeat('a',64),'STORED',now(),now(),now(),1,'receipt','EXPIRED',now())")
                .update();
        db.sql("update migration_item set status='CONFIRMED',compared_at=now()").update();
        db.sql("update migration_member set status='COMPLETED',compared_at=now() where member_id='user'")
                .update();
        var data = progressReader.execute("user", "001", null, 20).data();
        assertThat(data).hasSize(2);
        assertThat(data.getLast().reason()).contains("발급되지 않았습니다");
        assertThat(data.getLast().originalExpiresAt()).isNotNull();
    }

    @Test
    @DisplayName("API-ITG-07 원본 정정 때만 승인된 문의처를 안내한다")
    void heldRental() {
        linkForProgress("user");
        progressItem("RENTAL");
        db.sql("update migration_item set status='HELD',reason_code='ITG_RENTAL_MAPPING_UNKNOWN'")
                .update();
        var item = progressReader.execute("user", "001", null, 20).data().getLast();
        assertThat(item.reason()).contains("기존 기관");
        assertThat(item.contact()).isEqualTo("120");
        assertThat(item.nextAction()).isEqualTo("기존 기관의 안내를 확인해 주세요.");
        for (String code :
                java.util.List.of("ITG_TRANSFER_CONFLICT", "ITG_CLOSE_CHECK_FAILED", "ITG_MEMBER_CONFLICT")) {
            db.sql("update migration_item set reason_code=?").param(code).update();
            var held = progressReader.execute("user", "001", null, 20).data().getLast();
            assertThat(held.contact()).isEqualTo("120");
            assertThat(held.reason()).contains("기존 기관");
            assertThat(held.nextAction()).isEqualTo("기존 기관의 안내를 확인해 주세요.");
        }
        db.sql("update migration_item set reason_code='ITG_RENTAL_COPY_PENDING'")
                .update();
        assertThat(progressReader
                        .execute("user", "001", null, 20)
                        .data()
                        .getLast()
                        .contact())
                .isNull();
    }

    @Test
    @DisplayName("API-ITG-07 운영 중지 중 처리 중인 계정 요청은 선점하지 않는다")
    void pausedProcessing() {
        linkForProgress("user");
        db.sql(
                        "update transfer_request set status='PROCESSING',finalized_at=null,account_result=null,responded_at=null where request_id='r'")
                .update();
        db.sql("update tenant_state set status='PAUSED'").update();
        var list = json.createObjectNode();
        list.putObject("data")
                .put("tenantId", "001")
                .put("userId", "user")
                .putArray("accountRequestIds")
                .add("r");
        when(client.requests("user")).thenReturn(list);
        assertThat(progressReader.execute("user", "001", null, 20).data()).hasSize(1);
        verify(client, never()).members(anyString(), any());
    }

    @Test
    @DisplayName("API-ITG-07 마일리지 정정 보류 때 잔액 부족으로 단정하지 않는다")
    void walletHeldProgress() {
        linkForProgress("user");
        progressItem("WALLET");
        db.sql("update migration_item set status='HELD',reason_code='ITG_WALLET_HELD'")
                .update();
        var item = progressReader.execute("user", "001", null, 20).data().getLast();
        assertThat(item.status()).isEqualTo("HELD");
        assertThat(item.reason()).isEqualTo("마일리지 정정 확인 중");
        assertThat(item.contact()).isNull();
        assertThat(item.nextAction()).isNull();
    }

    @Autowired
    RetentionAlerts retention;

    @Test
    @DisplayName("F-ITG-15 파기 확인 장애 해소 후 경보 제외")
    void resolvedBeforePurgeAlert() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '4 years'")
                .update();
        db.sql(
                        "update member_origin set purge_check_started_at=now()-interval '8 days',login_checked_at=now(),purge_login_verified=true")
                .update();
        retention.check();
        assertThat(db.sql("select count(*) from alert_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-15 파기 확인 지연 경보의 동시 실행 중복 방지")
    void purgeDelay() throws Exception {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '4 years'")
                .update();
        db.sql("update member_origin set purge_check_started_at=now()-interval '6 days 23 hours'")
                .update();
        retention.check();
        assertThat(db.sql("select count(*) from alert_request")
                        .query(Integer.class)
                        .single())
                .isZero();
        db.sql("update member_origin set purge_check_started_at=now()-interval '8 days'")
                .update();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(retention::check);
            var second = executor.submit(retention::check);
            first.get();
            second.get();
        }
        retention.check();
        retention.check();
        assertThat(db.sql("select count(*) from alert_request where error_class='ITG_RETRY_EXHAUSTED'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-15 경보 점검 실패 후에도 가입 대기를 대조한다")
    void alertFailure() {
        var failed = mock(RetentionAlerts.class);
        doThrow(new IllegalStateException()).when(failed).check();
        var checks = mock(WaitingChecks.class);
        when(checks.cutoff()).thenReturn(java.time.LocalTime.MIDNIGHT);
        new com.moduta.integration.infra.MemberExpirySchedule(db, recover, failed, checks, mock(RetentionNotice.class))
                .execute();
        verify(checks).execute(any(java.time.LocalDate.class));
    }
}
