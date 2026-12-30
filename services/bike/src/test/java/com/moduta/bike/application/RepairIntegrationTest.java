package com.moduta.bike.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.bike.domain.*;
import com.moduta.bike.infra.client.RepairClient;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@IntegrationTest
@SpringBootTest
class RepairIntegrationTest {
    @Autowired
    BikeRestrictions ops;

    @Autowired
    RedeliverClear redeliver;

    @Autowired
    BikeWriteRepository repo;

    @Autowired
    SubmitRepair submit;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate tx;

    @Autowired
    RepairTasks tasks;

    @MockitoBean
    RepairClient rental;

    String center = "", intake = "", no = "", actor = "";

    @BeforeEach
    void setup() {
        center = ops.id();
        intake = ops.id();
        actor = ops.id();
        var bike = repo.insert(ops.id(), ops.region(), BikeType.STANDARD, actor, ops.id());
        no = bike.bikeNo();
        ops.db
                .sql(
                        "insert into maintenance_center(center_id,center_name,address,latitude,longitude) values(?,?,'서울',37,127)")
                .params(center, center)
                .update();
        ops.db
                .sql("insert into repair_task(intake_id,bike_id,center_id,received_at) values(?,?,?,now())")
                .params(intake, bike.bikeId(), center)
                .update();
    }

    void assign(String type, int seq) {

        tx.executeWithoutResult(t -> {
            String bike = ops.db
                    .sql("select bike_id from bike where bike_no=? for update")
                    .param(no)
                    .query(String.class)
                    .single();
            var now = ops.changes.now();
            String reason = ops.db
                    .sql("select reason_id from bike_reason where bike_id=? and reason_type=? and basis_id is null")
                    .params(bike, type)
                    .query(String.class)
                    .optional()
                    .orElseGet(ops::id);
            ops.db.sql("""
             insert into bike_reason(reason_id,bike_id,reason_type,last_seq,reason_state,assigned_at)
             values(?,?,?,?,'ACTIVE',?)
             on conflict(reason_id) do update set reason_state=excluded.reason_state,last_seq=excluded.last_seq,assigned_at=excluded.assigned_at
             """).params(reason, bike, type, seq, now).update();
            ops.db.sql("""
             insert into reason_change(change_id,reason_id,applied_seq,source_kind,action_code,occurred_at,outcome,state_after)
             values(?,?,?,'RENTAL','ASSIGN',?,'APPLIED','ACTIVE')
             """).params(ops.id(), reason, seq, now).update();
            ops.publish(bike, no, now);
        });
    }

    SubmitRepair.Request request(String type) {
        return new SubmitRepair.Request(
                ops.id(), null, no, center, "수리", List.of(new SubmitRepair.Selection(type, null, 1)));
    }

    @Test
    @DisplayName("F-BIK-04 점검 사유 일부 해제 후 남은 사유를 해결하고 재전송해도 한 번만 반영한다")
    void partial() {
        assign("BREAKDOWN_REPORT", 1);
        assign("FIELD_FAULT", 1);
        assertThat(tasks.execute(center, null, 20)).isNotNull();
        var req = request("BREAKDOWN_REPORT");
        var first = submit.execute(intake, actor, req);
        assertThat(first.path("status").asString()).isEqualTo("PARTIAL");
        verifyNoInteractions(rental);
        when(rental.complete(eq(no), anyString(), any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return ops.json.readTree("{\"data\":{\"result\":\"APPLIED\",\"isFinal\":true}}");
        });
        var last = request("FIELD_FAULT");
        var done = submit.execute(intake, actor, last);
        assertThat(done.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(submit.execute(intake, actor, last)).isEqualTo(done);
        assertThat(submit.execute(intake, actor, req)).isEqualTo(first);
        int events = ops.db
                .sql("select count(*) from outbox_event")
                .query(Integer.class)
                .single();
        int changes = ops.db
                .sql("select count(*) from reason_change")
                .query(Integer.class)
                .single();
        var result = tasks.execute(intake);
        assertThat(result.canSubmit()).isFalse();
        assertThat(tasks.execute(intake)).isEqualTo(result);
        assertThat(ops.db
                        .sql("select count(*) from outbox_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(events);
        assertThat(ops.db
                        .sql("select count(*) from reason_change")
                        .query(Integer.class)
                        .single())
                .isEqualTo(changes);
        assertThat(ops.db
                        .sql(
                                "select count(*) from outbox_event where event_type='EV-BIK-03' and payload->>'submittedAt' is not null")
                        .query(Integer.class)
                        .single())
                .isOne();
        var published = ops.db
                .sql("select resolved_at from repair_submission where cleared_event_id is not null")
                .query(java.time.OffsetDateTime.class)
                .single();
        String original = ops.db
                .sql("select event_id::text||payload::text from outbox_event where event_type='EV-BIK-03'")
                .query(String.class)
                .single();
        for (int minutes : new int[] {10, 60, 1440, 2880, 4320}) {
            var due = published.plusMinutes(minutes);
            assertThat(redeliver.execute(due.minusSeconds(1))).isZero();
            ops.db
                    .sql("update outbox_event set status='SENT',sent_at=now() where event_type='EV-BIK-03'")
                    .update();
            var a = java.util.concurrent.CompletableFuture.supplyAsync(() -> redeliver.execute(due));
            var b = java.util.concurrent.CompletableFuture.supplyAsync(() -> redeliver.execute(due));
            assertThat(a.join() + b.join()).isOne();
            assertThat(ops.db
                            .sql(
                                    "select event_id::text||payload::text from outbox_event where event_type='EV-BIK-03' and status='PENDING'")
                            .query(String.class)
                            .single())
                    .isEqualTo(original);
        }
        assertThat(redeliver.execute(published.plusDays(4))).isZero();
        verify(rental).complete(eq(no), anyString(), any());
    }

    @Test
    @DisplayName("F-BIK-04 미래 순번과 단말 확인 사유는 제출할 수 없다")
    void invalid() {
        assign("LTE_FAULT", 1);
        assertThatThrownBy(() -> submit.execute(intake, actor, request("LTE_FAULT")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> submit.execute(intake, actor, request("FIELD_FAULT")))
                .isInstanceOf(BusinessException.class);
        assertThat(tasks.execute(intake).latestSubmissionId()).isNull();
        verifyNoInteractions(rental);
    }

    @Test
    @DisplayName("F-BIK-04 응답 유실 뒤 같은 정비 번호로 확인하고 새 사유는 유지한다")
    void replay() {
        assign("FIELD_FAULT", 1);
        when(rental.complete(eq(no), anyString(), any()))
                .thenReturn(
                        ops.json.readTree("{}"),
                        ops.json.readTree("{\"data\":{\"result\":\"APPLIED\",\"isFinal\":true}}"));
        var req = request("FIELD_FAULT");
        var pending = submit.execute(intake, actor, req);
        assertThat(pending.path("status").asString()).isEqualTo("VERIFYING");
        assign("FIELD_FAULT", 2);
        ops.db
                .sql("update repair_submission set next_retry_at=now() where submission_id=?")
                .param(req.submissionId())
                .update();
        submit.retry();
        var done = submit.execute(intake, actor, req);
        assertThat(done.path("operationStatus").asString()).isEqualTo("INSPECTION");
        verify(rental, times(2)).complete(eq(no), eq(pending.path("repairNo").asString()), any());
    }

    @Test
    @DisplayName("F-BIK-04 미등록 거절 이후 관리자 확인 번호가 있어야 재제출한다")
    void reviewed() {
        assign("FIELD_FAULT", 1);
        when(rental.complete(eq(no), anyString(), any()))
                .thenReturn(
                        ops.json.readTree(
                                "{\"data\":{\"result\":\"REJECTED\",\"rejectCode\":\"BIKE_NOT_REGISTERED\",\"isFinal\":true}}"),
                        ops.json.readTree("{\"data\":{\"result\":\"APPLIED\",\"isFinal\":true}}"));
        var req = request("FIELD_FAULT");
        assertThat(submit.execute(intake, actor, req).path("status").asString()).isEqualTo("REJECTED");
        assertThat(tasks.execute(intake).requiresReview()).isTrue();
        assertThatThrownBy(() -> submit.execute(intake, actor, request("FIELD_FAULT")))
                .isInstanceOf(BusinessException.class);
        var next = new SubmitRepair.Request(ops.id(), req.submissionId(), no, center, "재확인", req.resolvedReasons());
        assertThat(submit.execute(intake, actor, next).path("status").asString())
                .isEqualTo("COMPLETED");
    }

    private tools.jackson.databind.JsonNode reject(String code, boolean last) {
        var result = ops.json.createObjectNode();
        result.putObject("data")
                .put("result", "REJECTED")
                .put("rejectCode", code)
                .put("isFinal", last);
        return result;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-BIK-04 E3 재요청 직전 새 사유와 미응답 복구 구분")
    void pending(boolean extra) {
        assign("FIELD_FAULT", 1);
        when(rental.complete(eq(no), anyString(), any()))
                .thenReturn(reject(extra ? "KEY_PENDING" : "LIMIT_PENDING", false))
                .thenAnswer(i -> {
                    assertThat(ops.db
                                    .sql("select retry_reason from repair_submission")
                                    .query(String.class)
                                    .single())
                            .isEqualTo("NO_REPLY");
                    var r = ops.json.createObjectNode();
                    r.putObject("data").put("result", "APPLIED").put("isFinal", true);
                    return r;
                });
        var req = request("FIELD_FAULT");
        var first = submit.execute(intake, actor, req);
        if (extra) assign("BAD_SIGNATURE", 1);
        ops.db.sql("update repair_submission set next_retry_at=now()").update();
        submit.retry();
        assertThat(submit.execute(intake, actor, req).path("status").asString())
                .isEqualTo(extra ? "PARTIAL" : "COMPLETED");
        verify(rental, times(extra ? 1 : 2))
                .complete(eq(no), eq(first.path("repairNo").asString()), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("F-BIK-04 E4 운영 종료 증빙 마감과 재제출")
    void rejected(boolean ended) {
        assign("FIELD_FAULT", 1);
        when(rental.complete(eq(no), anyString(), any())).thenAnswer(i -> {
            if (ended)
                ops.db
                        .sql(
                                "insert into tenant_snapshot(current_status,is_registration_allowed,applied_no,applied_at,latest_change_no) values('ENDED',false,5,now(),5)")
                        .update();
            if (ended)
                ops.db
                        .sql(
                                "insert into registration_block(singleton_id,end_applied_no,ended_at,blocked_at) values(1,5,now(),now())")
                        .update();
            return reject("NOT_IN_MAINTENANCE", true);
        });
        assertThat(submit.execute(intake, actor, request("FIELD_FAULT"))
                        .path("status")
                        .asString())
                .isEqualTo("REJECTED");
        assertThat(ops.db
                        .sql("select evidence_closed_at is not null from repair_task")
                        .query(Boolean.class)
                        .single())
                .isEqualTo(ended);
        if (!ended)
            assertThat(submit.execute(intake, actor, request("FIELD_FAULT"))
                            .path("status")
                            .asString())
                    .isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("F-BIK-04 정비 확정이 73시간 늦어도 최초 발행부터 재전달한다")
    void delayedClear() {
        assign("BREAKDOWN_REPORT", 1);
        when(rental.complete(eq(no), anyString(), any()))
                .thenReturn(
                        ops.json.readTree("{}"),
                        ops.json.readTree("{\"data\":{\"result\":\"APPLIED\",\"isFinal\":true}}"));
        var req = request("BREAKDOWN_REPORT");
        var pending = submit.execute(intake, actor, req);
        assertThat(pending.path("status").asString()).isEqualTo("VERIFYING");

        ops.db
                .sql("update repair_submission set submitted_at=submitted_at-interval '73 hours',next_retry_at=now()")
                .update();
        submit.retry();
        assertThat(ops.db
                        .sql(
                                "select next_clear_at=resolved_at+interval '10 minutes' and resolved_at>submitted_at+interval '72 hours' from repair_submission")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }
}
