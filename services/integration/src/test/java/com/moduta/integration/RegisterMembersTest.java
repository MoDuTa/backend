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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class RegisterMembersTest {
    @Autowired
    JdbcClient db;

    @Autowired
    RegisterMembers service;

    @Autowired
    AccountLink link;

    @Autowired
    CloseDroppedMembers close;

    @Autowired
    JsonMapper json;

    @MockitoBean
    MigrationAccountClient client;

    @BeforeEach
    void setup(org.junit.jupiter.api.TestInfo info) {
        var f = new MigrationFixtures(db);
        if (info.getTestMethod().orElseThrow().getName().equals("revoke"))
            db.sql("""
INSERT INTO tenant_state(status,decision_flags,applied_no,applied_at,change_no,migration_scope,scope_ref,scope_org_ids,scope_confirmed_at)
VALUES ('READY','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now())
""").update();
        else f.tenant(info.getTestMethod().orElseThrow().getName().startsWith("deadline") ? "2 years" : "1 day");
        f.source();
        f.roster();
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('file','roster','ORG','config','MEMBER','members',repeat('a',64),1)")
                .update();
        db.sql("insert into member_origin(origin_id,source_system_id,legacy_member_id) values('o','SOURCE','0001')")
                .update();
        db.sql(
                        "insert into migration_member(member_id,migration_id,origin_id,status) values('m','roster','o','STAGED')")
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,account_ref,normalized_data) values('t','file',2,'m','ref','{\"manifest\":\"manifest\"}')")
                .update();
        when(client.check(any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return json.readTree("{\"data\":{\"status\":\"DONE\",\"sourceVersion\":\"roster\",\"duplicates\":[]}}");
        });
    }

    private JsonNode reply(JsonNode body, String result) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        var root = json.createObjectNode();
        var out = root.putObject("data").putArray("members");
        for (var row : body.path("members")) {
            var item = out.addObject()
                    .put("result", result)
                    .put("sourceSystemId", row.path("sourceSystemId").asString())
                    .put("legacyMemberId", row.path("legacyMemberId").asString())
                    .put("accountRequestId", row.path("accountRequestId").asString());
            if (result.equals("WAITING"))
                item.put("isFirstLoginPending", true).put("firstAcceptedAt", "2026-12-20T00:00:00Z");
            if (result.equals("HELD")) item.put("reason", "PASS_REQUIRED");
            if (result.equals("CLOSED"))
                item.put("closeType", "REQUEST_CLOSED").put("closedAt", "2026-12-29T00:01:02Z");
        }
        return root;
    }

    @Test
    @DisplayName("F-ITG-09 가입 대기와 PASS 보류는 번호 없이 저장하고 최초 연결 통지가 와야 번호를 채운다")
    void pass() {
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "HELD"));
        service.execute("roster", "서울");
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_PASS_REQUIRED");
        String id = db.sql("select request_id from transfer_request")
                .query(String.class)
                .single();
        var event = json.createObjectNode().put("userId", "linked").put("completedAt", "2026-12-01T00:00:00Z");
        event.putArray("accountRequestIds").add(id);
        link.execute("EV-ACC-12", event);
        link.execute("EV-ACC-12", event);
        assertThat(db.sql("select user_id from member_origin where not is_first_login_pending")
                        .query(String.class)
                        .single())
                .isEqualTo("linked");
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("KEEPING");
    }

    @Test
    @DisplayName("F-ITG-09 응답 유실 시 같은 묶음 키로 재전송하며 가입 대기 요청 번호로 종료한다")
    void waiting() {
        when(client.members(anyString(), any()))
                .thenThrow(new IllegalStateException("응답 유실"))
                .thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        assertThatThrownBy(() -> service.execute("roster", "서울")).isInstanceOf(IllegalStateException.class);
        String batch = db.sql("select batch_key from transfer_request")
                .query(String.class)
                .single();
        service.execute("roster", "서울");
        service.execute("roster", "서울");
        verify(client, times(2)).members(eq(batch), any());
        assertThat(db.sql("select account_result from transfer_request where result_ref is null")
                        .query(String.class)
                        .single())
                .isEqualTo("WAITING");
        new MigrationFixtures(db).batch("final", "roster", "FINAL");
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('d','final','ORG','config','DROPPED','drop',repeat('b',64),1)")
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,normalized_data) values('d','d',2,'{\"owner\":{\"sourceSystemId\":\"SOURCE\",\"legacyMemberId\":\"0001\"},\"values\":{\"closeReason\":\"REVOKED\"}}')")
                .update();
        when(client.close(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            assertThat(body.path("migrationRef").asString()).isEqualTo("roster");
            assertThat(body.path("members").path(0).path("accountRequestId").asString())
                    .isEqualTo(db.sql("select request_id from transfer_request where purpose='ACCOUNT'")
                            .query(String.class)
                            .single());
            return reply(body, "CLOSED");
        });
        close.execute("final");
        close.execute("final");
        verify(client).close(any());
        assertThat(db.sql("select count(*) from temporary_record where member_id is not null")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(db.sql(
                                "select count(*) from transfer_request where purpose='MEMBER_CLOSE' and finalized_at='2026-12-29T00:01:02Z'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(db.sql("select count(*) from member_origin where terminated_at is not null")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    @DisplayName("F-ITG-09 기관 사전 검사 불일치 회원은 등록 요청에서 제외한다")
    void duplicate() {
        when(client.check(any()))
                .thenReturn(
                        json.readTree(
                                "{\"data\":{\"status\":\"DONE\",\"sourceVersion\":\"roster\",\"duplicates\":[{\"sourceSystemId\":\"SOURCE\",\"legacyMemberId\":\"0001\",\"reason\":\"DUPLICATE\"}]}}"));
        service.execute("roster", "서울");
        verify(client, never()).members(anyString(), any());
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
    }

    @Autowired
    SignupMismatch mismatch;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    private JsonNode mismatchReply(JsonNode body) {
        var response = reply(body, "HELD");
        var row = (tools.jackson.databind.node.ObjectNode)
                response.path("data").path("members").path(0);
        row.put("reason", "NAME_MISMATCH")
                .put("firstRequestId", row.path("accountRequestId").asString());
        return response;
    }

    @Test
    @DisplayName("F-ITG-09 응답 전 통지는 새 키로 대조하고 늦은 가입 대기와 연결 통지는 보류를 되돌리지 않는다")
    void earlyMismatch() {
        var keys = new java.util.HashSet<String>();
        when(client.members(anyString(), any())).thenAnswer(i -> {
            assertThat(keys.add(i.getArgument(0))).isTrue();
            JsonNode body = i.getArgument(1);
            if (keys.size() > 1) return mismatchReply(body);
            String id = body.path("members").path(0).path("accountRequestId").asString();
            var event = json.createObjectNode().put("accountRequestId", id).put("holdReason", "NAME_MISMATCH");
            var apply = mismatch.prepare(event);
            tx.executeWithoutResult(t -> apply.run());
            return reply(body, "WAITING");
        });
        service.execute("roster", "서울");
        var id = db.sql("select request_id from transfer_request")
                .query(String.class)
                .single();
        var linked = json.createObjectNode().put("userId", "late").put("completedAt", "2026-12-01T00:00:00Z");
        linked.putArray("accountRequestIds").add(id);
        link.execute("EV-ACC-12", linked);
        assertThat(keys).hasSize(2);
        assertThat(db.sql("select count(*) from member_origin where user_id is not null")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_NAME_MISMATCH");
    }

    @Test
    @DisplayName("F-ITG-09 가입 대기 통지 유실은 최초 번호를 대조하고 같은 회원만 한 번 보류한다")
    void missedMismatch() {
        when(client.members(anyString(), any()))
                .thenAnswer(i -> reply(i.getArgument(1), "WAITING"))
                .thenAnswer(i -> mismatchReply(i.getArgument(1)));
        service.execute("roster", "서울");
        var id = db.sql("select request_id from transfer_request")
                .query(String.class)
                .single();
        assertThat(mismatch.recheck(id)).isTrue();
        assertThat(mismatch.recheck(id)).isTrue();
        verify(client, times(2)).members(anyString(), any());
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_NAME_MISMATCH");
    }

    @Autowired
    com.moduta.integration.infra.AccountLinkListener listener;

    @Test
    @DisplayName("F-ITG-09 보류 통지는 지역과 키를 확인하고 같은 통지를 중복 반영하지 않는다")
    void tenantAndKey() {
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        service.execute("roster", "서울");
        var id = db.sql("select request_id from transfer_request")
                .query(String.class)
                .single();
        var at = java.time.OffsetDateTime.now();
        var data = json.createObjectNode()
                .put("accountRequestId", id)
                .put("heldAt", at.toString())
                .put("holdReason", "BIRTH_DATE_MISMATCH");
        var event =
                new com.moduta.common.event.EventEnvelope(java.util.UUID.randomUUID(), "EV-ACC-14", 1, at, "001", data);
        String topic = "central.account.first-login-completed-region-";
        listener.handle(event, topic + "002", "001:" + id);
        assertThatThrownBy(() -> listener.handle(event, topic + "001", "002:" + id))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("KEEPING");
        listener.handle(event, topic + "001", "001:" + id);
        listener.handle(event, topic + "001", "001:" + id);
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_BIRTH_DATE_MISMATCH");
        verify(client).members(anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-09 EV-ACC-13 보류 해제 후 이전 통지 무시")
    void holdOrder() {
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        service.execute("roster", "서울");
        db.sql("update member_origin set user_id='user'").update();
        var data = json.createObjectNode().put("userId", "user").put("holdReason", "NAME_MISMATCH");
        data.putArray("accountRequestIds")
                .add(db.sql("select request_id from transfer_request")
                        .query(String.class)
                        .single());
        link.execute("EV-ACC-13", data.put("changeType", "HELD").put("changedAt", "2026-12-01T00:00:00Z"));
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
        link.execute("EV-ACC-13", data.put("changeType", "RELEASED").put("changedAt", "2026-12-02T00:00:00Z"));
        link.execute("EV-ACC-13", data.put("changeType", "HELD").put("changedAt", "2026-12-01T00:00:00Z"));
        assertThat(db.sql("select hold_reason from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_ACCOUNT_DEFERRED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"WITHDRAWING", "SOURCE_UNAVAILABLE", "MIGRATION_CLOSED"})
    @DisplayName("F-ITG-09 일시 보류와 종료 판정")
    void deferred(String reason) {
        boolean closed = reason.equals("MIGRATION_CLOSED");
        when(client.members(anyString(), any())).thenAnswer(i -> {
            var result = reply(i.getArgument(1), closed ? "CLOSED" : "HELD");
            ((tools.jackson.databind.node.ObjectNode)
                            result.path("data").path("members").path(0))
                    .put("reason", reason);
            return result;
        });
        service.execute("roster", "서울");
        assertThat(db.sql("select coalesce(hold_reason,status) from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo(closed ? "ENDED" : "ITG_ACCOUNT_DEFERRED");
    }

    @Test
    @DisplayName("F-ITG-09 응답 전 도착한 회원 연결 통지는 처리 완료로 기록하지 않는다")
    void earlyLink() {
        when(client.members(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            String id = body.path("members").path(0).path("accountRequestId").asString();
            var event = json.createObjectNode().put("userId", "late").put("completedAt", "2026-12-01T00:00:00Z");
            event.putArray("accountRequestIds").add(id);
            org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalStateException.class, () -> link.execute("EV-ACC-12", event));
            return reply(body, "WAITING");
        });
        service.execute("roster", "서울");
        verify(client).members(anyString(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-ITG-09 개시 경계에서 최초 종료 사유를 유지하고 개시 후 연결 계정의 이관만 종료한다")
    void revoke(boolean before) {
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        service.execute("roster", "서울");
        assertThat(db.sql("select count(*) from transfer_request where account_received_at='2026-12-20T00:00Z'")
                        .query(Integer.class)
                        .single())
                .isOne();
        var f = new MigrationFixtures(db);
        f.batch("old", "roster", "FINAL");
        f.member("oldMember", "old", "o");
        db.sql("update migration set is_current=false where migration_id='old'").update();
        f.batch("final", "old", "FINAL");
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('d','final','ORG','config','DROPPED','drop',repeat('b',64),1)")
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,normalized_data) values('d','d',2,'{\"owner\":{\"sourceSystemId\":\"SOURCE\",\"legacyMemberId\":\"0001\"},\"values\":{\"closeReason\":\"REVOKED\"}}')")
                .update();

        if (!before)
            db.sql("update tenant_state set service_opened_at=now(),status='ACTIVE'")
                    .update();
        var count = new java.util.concurrent.atomic.AtomicInteger();
        when(client.close(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
            assertThat(body.path("members").path(0).path("closeReason").asString())
                    .isEqualTo(before ? "REVOKED" : "POST_OPEN_REVOKED");
            if (before && count.incrementAndGet() == 1) throw new IllegalStateException("timeout");
            var answer = reply(body, before ? "CLOSED" : "REJECTED");
            if (!before)
                ((tools.jackson.databind.node.ObjectNode)
                                answer.path("data").path("members").path(0))
                        .put("reason", "NOT_FIRST_LOGIN_PENDING");
            return answer;
        });
        if (before) {
            assertThatThrownBy(() -> close.execute("final")).isInstanceOf(IllegalStateException.class);
            db.sql("update tenant_state set service_opened_at=now(),status='ACTIVE'")
                    .update();
        }
        close.execute("final");
        assertThat(db.sql("select end_reason from migration_member where member_id='oldMember'")
                        .query(String.class)
                        .single())
                .isEqualTo(before ? "MEMBER_CLOSED" : "WITHDRAWN");
        assertThat(db.sql("select count(*) from temporary_record where member_id is not null")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private void retention(boolean mixed) {
        var f = new MigrationFixtures(db);
        f.batch("final", "roster", "FINAL");
        f.member("fm", "final", "o");
        if (mixed) {
            db.sql(
                            "insert into member_origin(origin_id,source_system_id,legacy_member_id) values('other','SOURCE','0002')")
                    .update();
            db.sql(
                            "insert into migration_member(member_id,migration_id,origin_id,status) values('second','roster','other','STAGED')")
                    .update();
            db.sql(
                            "insert into temporary_record(record_id,file_id,line_no,member_id,account_ref,normalized_data) select 'two','file',3,'second','other-ref',normalized_data from temporary_record where record_id='t'")
                    .update();
            f.member("otherFinal", "final", "other");
        }
        db.sql(
                        "update migration_member set retention_years=case when origin_id='o' then 1 else 3 end where migration_id='final'")
                .update();
    }

    @Test
    @DisplayName("F-ITG-09 만료된 1년 회원만 제외하고 3년 회원을 등록한다")
    void deadlineMixed() {
        retention(true);
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        service.execute("roster", "서울");
        assertThat(db.sql("select origin_id from transfer_request")
                        .query(String.class)
                        .list())
                .containsExactly("other");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 0, 1})
    @DisplayName("F-ITG-09 EV-ACC-12 늦게 도착한 연결은 1년 만료 전 완료 건만 반영한다")
    void deadlineLink(int seconds) {
        when(client.members(anyString(), any())).thenAnswer(i -> reply(i.getArgument(1), "WAITING"));
        service.execute("roster", "서울");
        retention(false);
        String id = db.sql("select request_id from transfer_request")
                .query(String.class)
                .single();
        var end = db.sql("select service_opened_at+interval '1 year' from tenant_state")
                .query(java.time.OffsetDateTime.class)
                .single();
        var event = json.createObjectNode()
                .put("userId", "linked")
                .put("completedAt", end.plusSeconds(seconds).toString());
        event.putArray("accountRequestIds").add(id);
        link.execute("EV-ACC-12", event);
        assertThat(db.sql("select count(*) from member_origin where user_id='linked'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(seconds < 0 ? 1 : 0);
    }
}
