package com.moduta.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.ConfirmWithdrawal;
import com.moduta.integration.application.TransferRights;
import com.moduta.integration.infra.RightsClients.Billing;
import com.moduta.integration.infra.RightsClients.Mileage;
import com.moduta.integration.infra.RightsClients.Rental;
import com.moduta.integration.infra.WithdrawalCanceledListener;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-ITG-10·11·15 이용권 거절 사유 구분과 탈퇴 취소 뒤 재전송 */
@IntegrationTest
@SpringBootTest
class PassRejectionTest {
    private static final String PASS =
            "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}";

    @Autowired
    ConfirmWithdrawal confirm;

    @Autowired
    WithdrawalCanceledListener listener;

    @Autowired
    JdbcClient db;

    @Autowired
    TransferRights transfer;

    @Autowired
    JsonMapper json;

    @MockitoBean
    Billing billing;

    @MockitoBean
    Mileage mileage;

    @MockitoBean
    Rental rental;

    @MockitoBean
    TransferRights.LegacyPayment payment;

    private final List<String> requests = new ArrayList<>();
    private final List<JsonNode> bodies = new ArrayList<>();
    private final Deque<Consumer<ObjectNode>> replies = new ArrayDeque<>();

    @BeforeEach
    void init() {
        var fixtures = new MigrationFixtures(db);
        fixtures.tenant("1 day");
        fixtures.source();
        fixtures.roster();
        fixtures.batch("final", "roster", "FINAL");
        fixtures.origin("user", false);
        fixtures.member("member", "final", "user");
        fixtures.register("member", "user", "LINKED");
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('PASS','final','ORG','config','PASS','PASS',repeat('a',64),2)")
                .update();
        pass("A", 2);
        when(billing.send(anyString(), any())).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            bodies.add(((JsonNode) call.getArgument(1)).deepCopy());
            var root = json.createObjectNode();
            var data = root.putObject("data").put("successionRequestId", (String) call.getArgument(0));
            (replies.isEmpty() ? stored() : replies.poll()).accept(data);
            return root;
        });
    }

    private void pass(String id, int line) {
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash) values(?,'user','PASS','ORG','SOURCE',?,repeat('b',64))")
                .params(id, id)
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values(?,'PASS',?,'member',?,'WAITING')")
                .params(id, line, id)
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) values(?,'PASS',?,'member',?,cast(? as jsonb))")
                .params(id, line, id, PASS)
                .update();
    }

    private Consumer<ObjectNode> stored() {
        return data -> data.put("outcome", "STORED")
                .put("successionId", "issued" + requests.size())
                .put("initialState", "WAITING");
    }

    private static Consumer<ObjectNode> withdrawing(String withdrawal) {
        return data -> data.put("outcome", "WITHDRAWING").put("withdrawalRequestId", withdrawal);
    }

    private static Consumer<ObjectNode> ownedByOther() {
        return data -> data.put("outcome", "HELD").put("holdReason", "OWNED_BY_OTHER");
    }

    private void cancel(String user, String withdrawal) {
        var payload = json.createObjectNode().put("userId", user).put("withdrawalRequestId", withdrawal);
        listener.handle(new EventEnvelope(
                UUID.randomUUID(), "EV-ACC-03", 1, OffsetDateTime.now(ZoneOffset.UTC), null, payload));
    }

    private void confirmWithdrawal(String withdrawal) {
        var payload = json.createObjectNode()
                .put("userId", "user")
                .put("withdrawalRequestId", withdrawal)
                .put("confirmedAt", OffsetDateTime.now(ZoneOffset.UTC).toString());
        payload.putArray("accountRequestIds");
        confirm.execute(payload);
    }

    /** 재시도 간격이 지난 것처럼 마지막 거절 시각을 옮긴다. */
    private void elapse(String interval) {
        db.sql("update pass_rejection set rejected_at=rejected_at-cast(? as interval) where retried_at is null")
                .param(interval)
                .update();
    }

    private void exclude(String item) {
        db.sql("update migration_item set status='EXCLUDED',reason_code='INACTIVE_PASS' where item_id=?")
                .param(item)
                .update();
    }

    private String text(String sql) {
        return db.sql(sql).query(String.class).single();
    }

    private int count(String sql) {
        return db.sql(sql).query(Integer.class).single();
    }

    private String request() {
        return text("select concat_ws(' ',status,reason_code) from transfer_request where item_id='A'");
    }

    private String item(String id) {
        return db.sql("select concat_ws(' ',status,reason_code) from migration_item where item_id=?")
                .param(id)
                .query(String.class)
                .single();
    }

    private String member() {
        return text("select status from migration_member where member_id='member'");
    }

    @Test
    @DisplayName("F-ITG-10 E2 다른 회원에게 승계된 이용권은 409와 다른 사유로 보류하고 다시 보내지 않는다")
    void ownedByOtherIsSeparated() {
        replies.add(ownedByOther());

        transfer.execute("user");
        transfer.execute("user");

        assertThat(requests).hasSize(1);
        assertThat(request()).isEqualTo("HELD ITG_PASS_OWNED_BY_OTHER");
        assertThat(item("A")).isEqualTo("HELD ITG_PASS_OWNED_BY_OTHER");
        assertThat(member()).isNotEqualTo("COMPLETED");
        assertThat(
                        count(
                                "select count(*) from transfer_request where item_id='A' and responded_at is not null and result_ref is null"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource({"HELD,OWNED_BY_OTHER", "WITHDRAWING,"})
    @DisplayName("F-ITG-10 E7 미저장이라는 응답에 저장 결과가 섞이면 저장 여부를 단정하지 않는다")
    void contradictoryReply(String outcome, String reason) {
        replies.add(data -> {
            data.put("outcome", outcome).put("successionId", "issued").put("withdrawalRequestId", "101");
            if (reason != null) data.put("holdReason", reason);
        });

        transfer.execute("user");
        exclude("A");
        transfer.execute("user");

        assertThat(request()).isEqualTo("HELD ITG_TRANSFER_RESULT_INVALID");
        assertThat(count("select count(*) from pass_rejection")).isZero();
        assertThat(member()).isNotEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @CsvSource({"OWNED_BY_OTHER,true", "WITHDRAWING,true", "CONFLICT,false", "LOST,false"})
    @DisplayName("F-ITG-11 정정본에서 제외된 이용권은 저장하지 않았다는 응답이 있을 때만 회원을 완료한다")
    void excludedAfterRejection(String reply, boolean completed) {
        replies.add(
                switch (reply) {
                    case "OWNED_BY_OTHER" -> ownedByOther();
                    case "WITHDRAWING" -> withdrawing("101");
                    case "CONFLICT" ->
                        data -> {
                            throw RemoteCallException.error("billing", 409, "BIL_SUCCESSION_CONTENT_MISMATCH");
                        };
                    default ->
                        data -> {
                            throw new IllegalStateException("응답 유실");
                        };
                });

        transfer.execute("user");
        exclude("A");
        transfer.execute("user");

        assertThat(requests).hasSize(1);
        assertThat(member().equals("COMPLETED")).isEqualTo(completed);
    }

    @Test
    @DisplayName("F-ITG-10 P1 취소 통지를 거듭 받아도 처음 요청 번호와 내용으로 한 번만 다시 보내고 다음 이용권을 잇는다")
    void resendAfterCancel() {
        pass("B", 3);
        replies.add(withdrawing("101"));
        transfer.execute("user");
        assertThat(item("B")).isEqualTo("WAITING");

        cancel("other", "101");
        cancel("user", "999");
        transfer.execute("user");
        assertThat(requests).hasSize(1);

        elapse("2 seconds");
        cancel("user", "101");
        cancel("user", "101");
        assertThat(count("select count(*) from withdrawal_notice where user_id='user' and withdrawal_id='101'"))
                .isOne();
        transfer.execute("user");
        transfer.execute("user");
        cancel("user", "101");
        transfer.execute("user");

        assertThat(requests).hasSize(3);
        assertThat(requests.get(1)).isEqualTo(requests.getFirst());
        assertThat(bodies.get(1)).isEqualTo(bodies.getFirst());
        assertThat(requests.get(2)).isNotEqualTo(requests.getFirst());
        assertThat(count("select count(*) from migration_item where status='CONFIRMED'"))
                .isEqualTo(2);
        assertThat(text("select retry_result from pass_rejection")).isEqualTo("STORED");
        assertThat(member()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("F-ITG-10 E6 취소가 거절보다 먼저 오고 같은 번호로 다시 거절되면 간격을 늘려 다시 보낸다")
    void cancelArrivesFirst() {
        cancel("user", "101");
        replies.add(withdrawing("101"));
        replies.add(withdrawing("101"));

        transfer.execute("user");
        assertThat(item("A")).startsWith("RETRY");
        elapse("2 seconds");
        transfer.execute("user");
        assertThat(requests).hasSize(2);

        db.sql("update pass_rejection set rejected_at=clock_timestamp()+interval '1 day' where retried_at is null")
                .update();
        transfer.execute("user");
        assertThat(requests).hasSize(2);
        db.sql("update pass_rejection set rejected_at=clock_timestamp()-interval '1 day' where retried_at is null")
                .update();
        transfer.execute("user");

        assertThat(requests).hasSize(3).containsOnly(requests.getFirst());
        assertThat(item("A")).startsWith("CONFIRMED");
        assertThat(db.sql("select retry_result from pass_rejection order by attempt_no")
                        .query(String.class)
                        .list())
                .containsExactly("ITG_PASS_WITHDRAWAL_PENDING", "STORED");
    }

    @Test
    @DisplayName("F-ITG-10 P1 복원된 이용권과 후속 이용권이 모두 탈퇴 보류 중이면 먼저 보낸 것부터 재전송한다")
    void resendTwoCanceledPassesInFirstSendOrder() {
        replies.add(withdrawing("101"));
        transfer.execute("user");
        exclude("A");
        cancel("user", "101");

        pass("0", 3);
        replies.add(withdrawing("101"));
        transfer.execute("user");
        assertThat(requests).hasSize(2);

        db.sql("update migration_item set status='WAITING',reason_code=null where item_id='A'")
                .update();
        elapse("2 seconds");
        assertThat(transfer.pendingUsers()).contains("user");
        transfer.execute("user");
        transfer.execute("user");

        assertThat(requests).containsExactly(requests.get(0), requests.get(1), requests.get(0), requests.get(1));
        assertThat(member()).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("F-ITG-10 E6 다른 탈퇴 번호로 다시 거절되면 그 번호의 취소만 기다린다")
    void anotherWithdrawal() {
        replies.add(withdrawing("101"));
        replies.add(withdrawing("102"));
        transfer.execute("user");
        cancel("user", "101");
        elapse("2 seconds");
        transfer.execute("user");
        assertThat(requests).hasSize(2);

        cancel("user", "101");
        elapse("1 day");
        transfer.execute("user");
        assertThat(requests).hasSize(2);
        assertThat(item("A")).isEqualTo("HELD ITG_PASS_WITHDRAWAL_PENDING");

        cancel("user", "102");
        transfer.execute("user");
        assertThat(requests).hasSize(3).containsOnly(requests.getFirst());
        assertThat(item("A")).startsWith("CONFIRMED");
    }

    @Test
    @DisplayName("F-ITG-10 P1 정정본에서 제외된 이용권은 취소돼도 다시 보내지 않고 다음 이용권과 완료를 막지 않는다")
    void excludedBeforeCancel() {
        pass("B", 3);
        replies.add(withdrawing("101"));
        transfer.execute("user");
        exclude("A");
        transfer.execute("user");
        assertThat(requests).hasSize(1);

        elapse("2 seconds");
        cancel("user", "101");
        transfer.execute("user");
        transfer.execute("user");

        assertThat(requests).hasSize(2);
        assertThat(bodies.get(1).path("sourcePassId").asString()).isEqualTo("B");
        assertThat(item("A")).isEqualTo("EXCLUDED INACTIVE_PASS");
        assertThat(item("B")).startsWith("CONFIRMED");
        assertThat(member()).isEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    @DisplayName("F-ITG-10 P1 정정본이 새 판으로 들어와도 유효한 이용권만 처음 요청 번호와 내용으로 다시 보낸다")
    void resendInRevision(boolean kept, boolean revisedFirst) {
        replies.add(withdrawing("101"));
        transfer.execute("user");
        elapse("2 seconds");
        if (!revisedFirst) cancel("user", "101");
        revise(kept);
        if (revisedFirst) {
            transfer.execute("user");
            assertThat(requests).hasSize(1);
            cancel("user", "101");
        }
        transfer.execute("user");

        assertThat(requests).hasSize(kept ? 2 : 1).containsOnly(requests.getFirst());
        assertThat(bodies).containsOnly(bodies.getFirst());
        assertThat(text("select status from migration_item where import_item_id='A2'"))
                .isEqualTo(kept ? "CONFIRMED" : "EXCLUDED");
        assertThat(text("select status from migration_member where member_id='member2'"))
                .isEqualTo("COMPLETED");
    }

    private void revise(boolean kept) {
        db.sql("update migration set is_current=false where migration_id='final'")
                .update();
        var fixtures = new MigrationFixtures(db);
        fixtures.batch("revision", "final", "FINAL");
        fixtures.member("member2", "revision", "user");
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('PASS2','revision','ORG','config','PASS','PASS2',repeat('a',64),1)")
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status,reason_code) values('A2','PASS2',2,'member2','A',?,?)")
                .params(kept ? "WAITING" : "EXCLUDED", kept ? null : "INACTIVE_PASS")
                .update();
        if (kept)
            db.sql(
                            "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) values('A2','PASS2',2,'member2','A2',cast(? as jsonb))")
                    .param(PASS)
                    .update();
    }

    @Test
    @DisplayName("F-ITG-10 E2 정정으로 내용이 달라진 이용권은 취소돼도 예전 내용으로 다시 보내지 않는다")
    void changedBeforeCancel() {
        replies.add(withdrawing("101"));
        transfer.execute("user");
        db.sql(
                        "update temporary_record set normalized_data=jsonb_set(normalized_data,'{validDays}','\"7\"') where import_item_id='A'")
                .update();
        elapse("2 seconds");
        cancel("user", "101");
        transfer.execute("user");
        transfer.execute("user");

        assertThat(requests).hasSize(1);
        assertThat(item("A")).isEqualTo("HELD ITG_TRANSFER_CONFLICT");
        assertThat(count("select count(*) from pass_rejection where retried_at is not null"))
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-10 E2·E3 내용이 바뀌어 보류된 이용권이 다음 정정본에서 되살아나도 응답이 유실된 이용권과 서로 기다리지 않는다")
    void revivedPassAndLostPassDoNotWaitForEachOther() {
        pass("B", 3);
        replies.add(withdrawing("101"));
        replies.add(data -> {
            throw new IllegalStateException("응답 유실");
        });
        transfer.execute("user");

        reviseWithShorterPass("first", "final");
        elapse("1 day");
        cancel("user", "101");
        transfer.execute("user");
        transfer.execute("user");
        assertThat(revisedItem("A-first")).isEqualTo("HELD ITG_TRANSFER_CONFLICT");
        assertThat(text("select status from transfer_request where item_id='B'"))
                .isEqualTo("UNKNOWN");

        reviseWithShorterPass("second", "first");
        db.sql("update transfer_request set updated_at=now()-interval '1 day' where item_id='B'")
                .update();
        assertThat(revisedItem("A-second")).isEqualTo("WAITING");
        assertThat(transfer.pendingUsers()).containsExactly("user");
        transfer.execute("user");
        transfer.execute("user");

        assertThat(requests).containsExactly(requests.get(0), requests.get(1), requests.get(1));
        assertThat(revisedItem("B-second")).startsWith("CONFIRMED");
        assertThat(revisedItem("A-second")).isEqualTo("HELD ITG_TRANSFER_CONFLICT");
    }

    /** A의 유효기간만 7일로 줄이고 B는 그대로 둔 정정본을 넣는다. */
    private void reviseWithShorterPass(String id, String previous) {
        db.sql("update migration set is_current=false where migration_id=?")
                .param(previous)
                .update();
        var fixtures = new MigrationFixtures(db);
        fixtures.batch(id, previous, "FINAL");
        fixtures.member("member-" + id, id, "user");
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values(?,?,'ORG','config','PASS',?,repeat('a',64),2)")
                .params(id, id, id)
                .update();
        revisedPass(id, "A", 2, PASS.replace("\"validDays\":\"30\"", "\"validDays\":\"7\""));
        revisedPass(id, "B", 3, PASS);
    }

    private void revisedPass(String revision, String item, int line, String values) {
        String importId = item + "-" + revision;
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values(?,?,?,?,?,'WAITING')")
                .params(importId, revision, line, "member-" + revision, item)
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) values(?,?,?,?,?,cast(? as jsonb))")
                .params(importId, revision, line, "member-" + revision, importId, values)
                .update();
    }

    private String revisedItem(String importId) {
        return db.sql("select concat_ws(' ',status,reason_code) from migration_item where import_item_id=?")
                .param(importId)
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-ITG-10 P2 탈퇴가 확정되면 늦은 취소로 다시 열지 않는다")
    void confirmedBeforeCancel() {
        replies.add(withdrawing("102"));
        transfer.execute("user");
        confirmWithdrawal("102");
        cancel("user", "102");
        elapse("1 day");
        transfer.execute("user");

        assertThat(requests).hasSize(1);
        assertThat(request()).startsWith("ENDED");
        assertThat(member()).isEqualTo("ENDED");
        assertThat(text("select n.kind from pass_rejection r join withdrawal_notice n using(notice_id)"))
                .isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("F-ITG-10 P1 다시 보낸 요청의 응답을 기다리는 동안 탈퇴가 확정되면 늦은 거절로 되돌리지 않는다")
    void confirmedWhileResending() {
        replies.add(withdrawing("101"));
        replies.add(data -> {
            confirmWithdrawal("102");
            withdrawing("101").accept(data);
        });
        transfer.execute("user");
        elapse("2 seconds");
        cancel("user", "101");
        transfer.execute("user");
        elapse("1 day");
        transfer.execute("user");

        assertThat(requests).hasSize(2);
        assertThat(request()).startsWith("ENDED");
        assertThat(count("select count(*) from pass_rejection")).isOne();
    }

    @Test
    @DisplayName("F-ITG-10 E1 운영 중지 중에 받은 취소는 보관했다가 활성으로 돌아오면 다시 보낸다")
    void cancelWhilePaused() {
        replies.add(withdrawing("101"));
        transfer.execute("user");
        elapse("2 seconds");
        db.sql("update tenant_state set status='PAUSED'").update();
        cancel("user", "101");
        transfer.execute("user");
        assertThat(requests).hasSize(1);

        db.sql("update tenant_state set status='ACTIVE'").update();
        transfer.execute("user");
        assertThat(requests).hasSize(2);
        assertThat(item("A")).startsWith("CONFIRMED");
    }

    @Test
    @DisplayName("F-ITG-10 E3 거절 응답 이후 무응답 횟수를 다시 세고 같은 번호로 복구한다")
    void lostResend() {
        Consumer<ObjectNode> lost = data -> {
            throw new IllegalStateException("응답 유실");
        };
        for (int attempt = 1; attempt <= 10; attempt++) {
            replies.add(lost);
            transfer.execute("user");
            db.sql("update transfer_request set updated_at=now()-interval '6 minutes' where item_id='A'")
                    .update();
        }
        replies.add(withdrawing("101"));
        replies.add(lost);
        transfer.execute("user");
        assertThat(count("select attempt_no from pass_rejection")).isEqualTo(11);
        elapse("2 seconds");
        cancel("user", "101");
        transfer.execute("user");
        assertThat(request()).startsWith("UNKNOWN");
        assertThat(count("select count(*) from alert_request where error_class='ITG_TRANSFER_TIMEOUT'"))
                .isZero();

        db.sql("update transfer_request set updated_at=now()-interval '2 seconds' where item_id='A'")
                .update();
        transfer.execute("user");
        assertThat(requests).hasSize(13).containsOnly(requests.getFirst());
        assertThat(item("A")).startsWith("CONFIRMED");
        assertThat(text("select retry_result from pass_rejection")).isEqualTo("STORED");
    }

    @Test
    @DisplayName("EV-ACC-03 공용 토픽을 구독하고 번호가 빠진 통지는 저장하지 않는다")
    void cancelContract() throws Exception {
        assertThat(WithdrawalCanceledListener.class
                        .getMethod("handle", EventEnvelope.class)
                        .getAnnotation(KafkaListener.class)
                        .topics())
                .containsExactly("central.account.withdrawal-canceled");
        assertThatThrownBy(() -> cancel("user", "")).hasStackTraceContaining("탈퇴 취소 정보");
        assertThat(count("select count(*) from withdrawal_notice")).isZero();
    }
}
