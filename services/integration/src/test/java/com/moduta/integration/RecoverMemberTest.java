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
@SpringBootTest(properties = "moduta.migration.guidance-expiry.ORG=2099-01-01T00:00:00Z")
class RecoverMemberTest {
    @Autowired
    JdbcClient db;

    @Autowired
    RecoverMember recover;

    @Autowired
    ConfirmWithdrawal withdraw;

    @Autowired
    JsonMapper json;

    @MockitoBean
    MigrationAccountClient client;

    @BeforeEach
    void setup() {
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
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,purpose,request_hash,status,first_sent_at,attempt_no,batch_key,responded_at,account_result,finalized_at) values('r','m','o','ACCOUNT',repeat('a',64),'STORED',now(),1,'initial',now(),'WAITING',now())")
                .update();
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('f','roster','ORG','config','MEMBER','members',repeat('a',64),1)")
                .update();
        db.sql("""
 insert into temporary_record(record_id,file_id,line_no,member_id,request_id,account_ref,request_data)
 values('t','f',2,'m','r','ref','[{"migrationRef":"roster"},{"accountRequestId":"r","sourceSystemId":"SOURCE","legacyMemberId":"001","memberDataRef":"ref"}]')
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
    @DisplayName("기한 전 무호출, 무응답·보류 시 유지, 기한 종료 확인 직후 한 번만 파기")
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
    @DisplayName("응답 대기 중 회원 연결이 확정되면 늦은 만료 응답은 무시한다")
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
    @DisplayName("본인 조회에서 원래 요청과 새 묶음 키로 누락된 연결을 복구한다")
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
    @DisplayName("회원번호가 아직 없는 탈퇴 통지의 요청 번호를 대조하고 중복 종료하지 않는다")
    void withdrawal() {
        var notice = json.readTree(
                "{\"userId\":\"user\",\"withdrawalRequestId\":\"w\",\"confirmedAt\":\"2026-12-01T00:00:00Z\",\"accountRequestIds\":[\"r\"]}");
        withdraw.execute(notice);
        withdraw.execute(notice);
        assertThat(remaining()).isZero();
        assertThat(db.sql("select count(*) from withdrawal_notice")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("파기 대조에서 최초 요청이 다른 보류는 반영하지 않고 일치한 가입 보류만 유지한다")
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
    @DisplayName("운영 종료에서 미연결 가입 대기와 불일치 보류는 안내 없이 한 번만 닫는다")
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
    @DisplayName("미연결 가입 대기는 하루 뒤 고정 그룹으로 대조하고 재기동 중복과 만료 후 재호출을 막는다")
    void dailyGroup() {
        var day = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        db.sql("update member_origin set is_first_login_pending=true").update();
        assertThat(recover.dueWaiting(day)).isEmpty();
        db.sql(
                        "update transfer_request set first_sent_at=now()-interval '10 days',responded_at=now()-interval '10 days',finalized_at=now()-interval '10 days'")
                .update();
        assertThat(recover.dueWaiting(day)).containsExactly("r");
        when(client.members(anyString(), any())).thenAnswer(i -> {
            assertThat(recover.dueWaiting(day)).isEmpty();
            assertThat(recover.checkWaiting("r")).isEqualTo(RecoverMember.Result.DEFERRED);
            return response("HELD", "SOURCE_UNAVAILABLE");
        });
        recover.checkWaiting("r");
        verify(client).members(anyString(), any());
        assertThat(recover.dueWaiting(day)).isEmpty();
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("KEEPING");
        db.sql("update transfer_request set waiting_checked_at=now()-interval '8 days'")
                .update();
        assertThat(recover.dueWaiting(day)).containsExactly("r");
        opened();
        assertThat(recover.dueWaiting(day)).isEmpty();
        assertThat(recover.checkWaiting("r")).isEqualTo(RecoverMember.Result.DEFERRED);
        verifyNoMoreInteractions(client);
    }

    @Autowired
    EndPendingMembers pending;

    @Test
    @DisplayName("연결된 첫 로그인 대기 회원은 종료 전에 안내 명단에 등록하고 범위마다 한 번 집계한다")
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
}
