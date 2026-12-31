package com.moduta.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.ConfirmWithdrawal;
import com.moduta.integration.application.TransferRights;
import com.moduta.integration.infra.RightsClients.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest
class TransferRightsTest {
    @Autowired
    ConfirmWithdrawal withdraw;

    @Autowired
    TransactionTemplate tx;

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

    @Autowired
    com.moduta.integration.application.RetentionAlerts retention;

    @Test
    @DisplayName("F-ITG-15 후속 처리 기한 전 경보 제외")
    void beforeGraceEnds() {
        wallet();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '29 days'-interval '3 years'")
                .update();
        retention.check();
        assertThat(db.sql("select count(*) from alert_request")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-15 후속 처리 기한 경과 후 전송 중단과 경보")
    void stopAfterGrace() {
        wallet();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '30 days'-interval '3 years'")
                .update();
        retention.check();
        retention.check();
        transfer.execute("user");
        verifyNoInteractions(mileage);
        assertThat(db.sql("select count(*) from alert_request where error_class='ITG_RECOVERY_STOPPED'")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @BeforeEach
    void init() {
        var f = new MigrationFixtures(db);
        db.sql("""
 insert into tenant_state(status,decision_flags,applied_no,applied_at,change_no,migration_scope,scope_ref,scope_org_ids,scope_confirmed_at)
 values('READY','{}',1,now(),1,'REQUIRED','scope','["ORG"]',now())
 """).update();
        f.source();
        f.roster();
        f.batch("final", "roster", "FINAL");
        f.origin("user", false);
        f.member("member", "final", "user");
        f.register("member", "user", "LINKED");
    }

    private void item(String kind, String values) {
        db.sql(
                        "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values(?,'final','ORG','config',?,?,repeat('a',64),1)")
                .params(kind, kind, kind)
                .update();
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,wallet_unit,first_hash) values(?,'user',?,'ORG','SOURCE',?,case when ?='WALLET' then 'POINT' end,repeat('b',64))")
                .params(kind, kind, kind, kind)
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values(?,?,2,'member',?,'WAITING')")
                .params(kind, kind, kind)
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) values(?,?,2,'member',?,cast(? as jsonb))")
                .params(kind, kind, kind, values)
                .update();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"WALLET", "PAYMENT"})
    @DisplayName("F-ITG-10 마지막 권리 확정·결제 만료 응답과 탈퇴가 겹치면 탈퇴를 먼저 마치고 늦은 응답을 무시한다")
    void concurrentWithdrawal(String kind) throws Exception {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        var sent = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        org.mockito.stubbing.Answer<JsonNode> reply = call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            sent.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            if (kind.equals("WALLET")) return amount(call.getArgument(0), 22);
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("reflectRequestId", (String) call.getArgument(0))
                    .put("outcome", "REJECTED")
                    .put("rejectReason", "RETENTION_EXPIRED");
            return root;
        };
        if (kind.equals("WALLET")) {
            wallet();
            when(mileage.send(anyString(), any())).thenAnswer(reply);
        } else {
            var values = json.createObjectNode()
                    .put("paidAt", "2026-01-01T00:00:00Z")
                    .put("paidAmount", "100")
                    .put("productName", "day")
                    .put("paymentMethod", "CARD")
                    .put("paymentStatus", "PAID");
            item(kind, values.toString());
            when(payment.methodType(anyString(), anyString())).thenReturn(java.util.Optional.of("CARD"));
            when(payment.send(anyString(), any())).thenAnswer(reply);
        }
        var notice = json.createObjectNode()
                .put("userId", "user")
                .put("withdrawalRequestId", "w")
                .put("confirmedAt", "2026-12-01T00:00:00Z");
        notice.putArray("accountRequestIds");
        try (var pool = Executors.newSingleThreadExecutor()) {
            var worker = pool.submit(() -> transfer.execute("user"));
            try {
                assertThat(sent.await(15, TimeUnit.SECONDS)).isTrue();
                tx.executeWithoutResult(t -> {
                    db.sql("select origin_id from member_origin where user_id='user' order by origin_id for update")
                            .query(String.class)
                            .single();
                    release.countDown();
                    long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (!db.sql(
                                    "select exists(select from pg_stat_activity where pg_backend_pid()=any(pg_blocking_pids(pid)))")
                            .query(Boolean.class)
                            .single()) {
                        assertThat(System.nanoTime()).isLessThan(limit);
                        java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                    }
                    withdraw.execute(notice);
                });
            } finally {
                release.countDown();
            }
            worker.get(15, TimeUnit.SECONDS);
        }
        assertThat(db.sql("select status from transfer_request where purpose=?")
                        .param(kind)
                        .query(String.class)
                        .single())
                .isEqualTo("ENDED");
        assertThat(db.sql("select status from migration_member where member_id='member'")
                        .query(String.class)
                        .single())
                .isEqualTo("ENDED");
        assertThat(db.sql("select count(*) from temporary_record")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    private void wallet() {
        item("WALLET", "{\"sourceRecordId\":\"source\",\"sourceAmount\":\"22.995\"}");
    }

    private JsonNode amount(String request, int points) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        var root = json.createObjectNode();
        root.putObject("data")
                .put("requestId", request)
                .put("sourceRecordId", "source")
                .put("sourceAmount", "22.995")
                .put("walletUnit", "POINT")
                .put("conversionRule", "V1")
                .put("availableBefore", 100)
                .put("availableAfter", 100 + points)
                .put("initialPoints", points)
                .put("userId", "user")
                .put("outcome", "STORED")
                .put("migrationId", "wallet");
        return root;
    }

    @Test
    @DisplayName("F-ITG-10 계정 연결과 개시 뒤 세 종류의 권리를 한 번씩만 저장하고 임시 본문을 지운다")
    void confirmed() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\",\"unsupportedConditions\":\"횟수제한\"}");
        item(
                "RENTAL",
                "{\"bikeNo\":\"001-000001\",\"rentStationId\":\"start\",\"returnStationId\":\"end\",\"startedAt\":\"2026-01-01T00:00:00Z\",\"endedAt\":\"2026-01-01T01:00:00Z\",\"endReason\":\"RETURNED\",\"legacyFee\":\"1200\",\"legacyFeeUnit\":\"KRW\"}");
        when(mileage.send(anyString(), any())).thenAnswer(i -> amount(i.getArgument(0), 22));
        when(billing.send(anyString(), any())).thenAnswer(i -> {
            JsonNode sent = i.getArgument(1);
            assertThat(sent.path("unsupportedConditions").path(0).asString()).isEqualTo("횟수제한");
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("successionRequestId", (String) i.getArgument(0))
                    .put("outcome", "STORED")
                    .put("successionId", "issued")
                    .put("initialState", "WAITING");
            return root;
        });
        when(rental.send(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("reflectRequestId", body.path("reflectRequestId").asString())
                    .put("outcome", "SAVED")
                    .put("historyId", "history")
                    .set("saved", body);
            return root;
        });
        assertThat(transfer.pendingUsers()).containsExactly("user");
        transfer.execute("user");
        assertThat(transfer.pendingUsers()).isEmpty();
        transfer.execute("user");
        assertThat(db.sql("select count(*) from migration_item where status='CONFIRMED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(db.sql("select count(*) from temporary_record")
                        .query(Integer.class)
                        .single())
                .isZero();
        verify(rental).send(anyString(), any());
        verify(mileage).send(anyString(), any());
        verify(billing).send(anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-10 미개시와 로그인 대기는 모두 전송을 차단한다")
    void gated() {
        wallet();

        transfer.execute("user");
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()-interval '1 day'")
                .update();
        db.sql("update member_origin set is_first_login_pending=true").update();
        transfer.execute("user");
        verifyNoInteractions(billing, rental, mileage);
    }

    @Test
    @DisplayName("F-ITG-10 응답 유실 뒤 기존 번호로 재시도하고 원금 환산 오류는 보류한다")
    void mismatch() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        when(mileage.send(anyString(), any()))
                .thenThrow(new IllegalStateException("응답 유실"))
                .thenAnswer(i -> amount(i.getArgument(0), 23));
        transfer.execute("user");
        String key = db.sql("select request_id from transfer_request where purpose='WALLET'")
                .query(String.class)
                .single();
        transfer.execute("user");
        verify(mileage, times(1)).send(eq(key), any());
        db.sql("update transfer_request set updated_at=now()-interval '1 minute' where purpose='WALLET'")
                .update();
        transfer.execute("user");
        verify(mileage, times(2)).send(eq(key), any());
        assertThat(db.sql("select status from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
    }

    @Test
    @DisplayName("F-ITG-10 확정 409는 미응답으로 다시 보내지 않는다")
    void conflict() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        when(mileage.send(anyString(), any()))
                .thenThrow(com.moduta.common.core.error.RemoteCallException.error(
                        "mileage", 409, "MIL_MIGRATION_REQUEST_CONFLICT"));
        transfer.execute("user");
        transfer.execute("user");
        verify(mileage).send(anyString(), any());
        assertThat(db.sql("select reason_code from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_TRANSFER_CONFLICT");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"SAVED", "NONE", "EARLY", "MISSING", "GRACE", "CROSSING", "RETRY_SAVED", "PROCESSING_NONE"})
    @org.junit.jupiter.api.DisplayName("F-ITG-15 결제 미확정 결과와 조회 시작 시점의 마감 자격 대조")
    void paymentLookup(String outcome) {
        boolean retry = outcome.startsWith("RETRY_");
        boolean processing = outcome.startsWith("PROCESSING_");
        String expected = outcome.substring(outcome.lastIndexOf('_') + 1);
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        var v = json.createObjectNode()
                .put("paidAt", "2026-01-01")
                .put("paymentStatus", "PAID")
                .put("paidAmount", "100")
                .put("paymentMethod", "raw")
                .put("productName", "pass");
        item("PAYMENT", v.toString());
        when(payment.methodType("SOURCE", "raw")).thenReturn(java.util.Optional.of("CARD"));
        when(payment.send(anyString(), any())).thenThrow(new IllegalStateException("lost"));
        transfer.execute("user");
        if (expected.equals("SAVED") || processing) {
            db.sql("update migration set is_current=false where migration_id='final'")
                    .update();
            var fixtures = new MigrationFixtures(db);
            fixtures.batch("revision", "final", "FINAL");
            fixtures.member("revised", "revision", "user");
            db.sql(
                            "insert into migration_file(file_id,migration_id,legacy_org_id,config_id,kind,object_ref,content_hash,expected_rows) values('newfile','revision','ORG','config','PAYMENT','newobject',repeat('b',64),1)")
                    .update();
            db.sql(
                            "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values('newitem','newfile',2,'revised','PAYMENT','WAITING')")
                    .update();
            db.sql(
                            "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) select 'newtemp','newfile',2,'revised','newitem',normalized_data from temporary_record where import_item_id='PAYMENT'")
                    .update();
        }
        if (retry || processing) {
            db.sql("update transfer_request set updated_at=now()-interval '6 minutes' where purpose='PAYMENT'")
                    .update();
            transfer.execute("user");
            assertThat(db.sql("select status from migration_item where import_item_id='newitem'")
                            .query(String.class)
                            .single())
                    .isEqualTo("RETRY");
            if (processing)
                db.sql("update migration_item set status='PROCESSING' where import_item_id='newitem'")
                        .update();
        }
        var body = json.readTree(db.sql("select request_data::text from temporary_record where request_id is not null")
                .query(String.class)
                .single());
        String request = body.path("reflectRequestId").asString();
        var root = json.createObjectNode();
        var rows = root.putObject("data").putArray("items");
        if (!outcome.equals("MISSING")) {
            var row = rows.addObject()
                    .put("reflectRequestId", request)
                    .put(
                            "outcome",
                            outcome.equals("CROSSING") || outcome.equals("EARLY")
                                    ? "NONE"
                                    : outcome.equals("GRACE") ? "SAVED" : expected);
            if (expected.equals("SAVED") || outcome.equals("GRACE")) {
                row.put("paymentId", "stored");
                var saved = row.putObject("saved").put("savedAt", "2026-02-01T00:00:00Z");
                for (String name : body.propertyNames())
                    if (!name.equals("reflectRequestId")) saved.set(name, body.path(name));
            }
        }
        if (outcome.equals("GRACE"))
            db.sql("update temporary_record set expires_at=now()-interval '1 hour' where request_id=?")
                    .param(request)
                    .update();
        else if (expected.equals("SAVED"))
            db.sql("update tenant_state set status='ENDED'").update();
        else
            db.sql("update payment_check set expires_at=now()-cast(? as interval)")
                    .param(outcome.equals("EARLY") || outcome.equals("CROSSING") ? "23 hours" : "25 hours")
                    .update();
        when(payment.find(anyString(), eq(request))).thenAnswer(call -> {
            if (outcome.equals("CROSSING"))
                db.sql("update payment_check set expires_at=now()-interval '25 hours'")
                        .update();
            return root;
        });
        transfer.checkPayments();
        transfer.checkPayments();
        transfer.execute("user");
        if (expected.equals("SAVED") || processing) {
            assertThat(db.sql("select count(*) from migration_item where status=?")
                            .param(processing ? "EXCLUDED" : "CONFIRMED")
                            .query(Integer.class)
                            .single())
                    .isEqualTo(2);
            assertThat(db.sql("select status from migration_member where member_id='revised'")
                            .query(String.class)
                            .single())
                    .isEqualTo("COMPLETED");
            assertThat(db.sql("select count(*) from temporary_record")
                            .query(Integer.class)
                            .single())
                    .isZero();
        }
        verify(payment, times(retry || processing ? 2 : 1)).send(anyString(), any());
        verify(payment).find(anyString(), eq(request));
        assertThat(db.sql("select status from transfer_request where purpose='PAYMENT'")
                        .query(String.class)
                        .single())
                .isEqualTo(
                        switch (expected) {
                            case "SAVED", "GRACE" -> "STORED";
                            case "NONE" -> "ENDED";
                            default -> "UNKNOWN";
                        });
    }

    @Test
    @org.junit.jupiter.api.DisplayName("F-ITG-10 종료일이 있는 미사용 이용권 보류")
    void unusedPassWithEnd() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "PASS",
                json.createObjectNode()
                        .put("used", "false")
                        .put("expiresAt", "2030-01-01T00:00:00Z")
                        .toString());
        transfer.execute("user");
        verifyNoInteractions(billing);
        assertThat(db.sql("select status from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "SAVED",
                "LINKED",
                "LOCAL_LINK",
                "LOCAL_CONFLICT",
                "MISMATCH",
                "REJECTED",
                "OLD",
                "UNKNOWN_METHOD",
                "RETRY"
            })
    @DisplayName("F-ITG-10 API-PAY-15 개시 후 결제 원문과 저장·연결·거절 결과 대조")
    void paymentAfterOpening(String result) {
        boolean local = result.startsWith("LOCAL_");
        boolean refund = result.equals("LINKED") || local;
        var original = json.createObjectNode();
        var input = json.createObjectNode()
                .put("paidAt", "2026-01-01T00:00:00Z")
                .put("paidAmount", "100")
                .put("productName", "day")
                .put("paymentMethod", "CARD")
                .put("paymentStatus", refund ? "REFUNDED" : "PAID");
        if (result.equals("OLD") || refund) input.put("paidAt", "2019-01-01");
        if (refund)
            input.put("legacyPassId", "P")
                    .put("refundedAt", "2026-01-01T01:00:00Z")
                    .put("refundAmount", "80");
        item("PAYMENT", input.toString());
        transfer.execute("user");
        verifyNoInteractions(payment);
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        if (result.equals("OLD") || result.equals("UNKNOWN_METHOD")) {
            transfer.execute("user");
            verify(payment, never()).send(anyString(), any());
            assertThat(db.sql("select status from migration_item")
                            .query(String.class)
                            .single())
                    .isEqualTo(result.equals("OLD") ? "EXCLUDED" : "HELD");
            if (result.equals("OLD")) assertPaymentFinished();
            return;
        }
        when(payment.methodType(anyString(), anyString()))
                .thenReturn(java.util.Optional.of("CARD"))
                .thenReturn(java.util.Optional.empty());
        var sent = new java.util.ArrayList<JsonNode>();
        when(payment.send(anyString(), any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(1);
            sent.add(body);
            if (result.equals("RETRY") && sent.size() == 1) throw new IllegalStateException("timeout");
            assertThat(body.has("paymentStatus") || body.has("legacyPassId")).isFalse();
            assertThat(body.path("legacyOrgId").asString()).isEqualTo("ORG");
            assertThat(body.has("sourcePassId")).isEqualTo(refund);
            assertThat(body.path("amount").asInt()).isEqualTo(100);
            assertThat(body.path("reflectRequestId").asString()).isEqualTo((String) i.getArgument(0));
            if (refund) {
                assertThat(body.path("closedAtPrecision").asString()).isEqualTo("DATE");
                assertThat(body.path("closedAt").asString()).isEqualTo("2019-01-01T00:00:00+09:00");
                assertThat(body.path("refundCompletedAtPrecision").asString()).isEqualTo("SECOND");
            }
            if (refund) assertThat(body.path("refundAmount").asInt()).isEqualTo(80);
            var root = json.createObjectNode();
            var data = root.putObject("data").put("reflectRequestId", (String) i.getArgument(0));
            if (result.equals("REJECTED")) {
                data.put("outcome", "REJECTED").put("rejectReason", "RETENTION_EXPIRED");
                return root;
            }
            data.put("outcome", refund ? "LINKED" : "SAVED").put("paymentId", "payment");
            if (refund) data.put("firstReflectRequestId", "initial");
            var saved = data.putObject("saved");
            for (String name : body.propertyNames())
                if (!name.equals("reflectRequestId")) saved.set(name, body.path(name));
            if (refund && !local) saved.put("tenantId", "999");
            saved.put("savedAt", "2026-01-02T00:00:00Z");
            if (local)
                original.putObject("data")
                        .putArray("items")
                        .addObject()
                        .put("reflectRequestId", "initial")
                        .put("outcome", "SAVED")
                        .put("paymentId", result.equals("LOCAL_LINK") ? "payment" : "other")
                        .set("saved", saved);
            if (result.equals("MISMATCH")) saved.put("amount", 101);
            return root;
        });
        transfer.execute("user");
        if (result.equals("RETRY"))
            db.sql("update transfer_request set updated_at=now()-interval '6 minutes' where purpose='PAYMENT'")
                    .update();
        transfer.execute("user");
        verify(payment, times(result.equals("RETRY") ? 2 : 1)).send(anyString(), any());
        if (result.equals("RETRY")) assertThat(sent.get(1)).isEqualTo(sent.get(0));
        if (result.equals("REJECTED")) assertPaymentFinished();
        if (local) {
            var none = json.createObjectNode();
            none.putObject("data")
                    .putArray("items")
                    .addObject()
                    .put("reflectRequestId", "initial")
                    .put("outcome", "NONE");
            when(payment.find(anyString(), eq("initial")))
                    .thenThrow(new IllegalStateException("timeout"))
                    .thenReturn(none)
                    .thenReturn(original);
            for (int attempt = 1; attempt <= 2; attempt++) {
                transfer.checkPayments();
                assertThat(db.sql("select failures from payment_check where checked_hash is null")
                                .query(Integer.class)
                                .single())
                        .isEqualTo(attempt);
                db.sql("update payment_check set next_check_at=now()").update();
            }
            transfer.checkPayments();
            transfer.checkPayments();
            verify(payment, times(3)).find(anyString(), eq("initial"));
            assertThat(db.sql("select linked_hash=checked_hash from payment_check")
                            .query(Boolean.class)
                            .single())
                    .isEqualTo(result.equals("LOCAL_LINK"));
        } else if (refund) {
            transfer.checkPayments();
            verify(payment, never()).find(anyString(), anyString());
        }
        assertThat(db.sql("select status from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo(result.equals("MISMATCH") ? "HELD" : result.equals("REJECTED") ? "EXCLUDED" : "CONFIRMED");
        assertThat(db.sql("select status from transfer_request where purpose='PAYMENT'")
                        .query(String.class)
                        .single())
                .isEqualTo(result.equals("MISMATCH") ? "HELD" : result.equals("REJECTED") ? "REJECTED" : "STORED");
    }

    @Test
    @DisplayName("F-ITG-10 E5 대여 사본 준비 뒤 같은 번호로 재시도")
    void copyPending() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "RENTAL",
                "{\"bikeNo\":\"001-000001\",\"rentStationId\":\"start\",\"returnStationId\":\"end\",\"startedAt\":\"2026-01-01T00:00:00Z\",\"endedAt\":\"2026-01-01T01:00:00Z\",\"endReason\":\"RETURNED\",\"legacyFee\":\"1200\",\"legacyFeeUnit\":\"KRW\"}");
        when(rental.send(anyString(), any())).thenAnswer(i -> {
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("reflectRequestId", (String) i.getArgument(0))
                    .put("outcome", "HELD");
            return root;
        });
        transfer.execute("user");
        var request = db.sql("select request_id from transfer_request where reason_code='ITG_RENTAL_COPY_PENDING'")
                .query(String.class)
                .single();
        transfer.execute("user");
        verify(rental).send(eq(request), any());
        assertThat(transfer.pendingUsers()).isEmpty();
        db.sql(
                        "update transfer_request set responded_at=now()-interval '6 minutes',first_sent_at=now()-interval '7 minutes' where purpose='RENTAL'")
                .update();
        transfer.execute("user");
        verify(rental, times(2)).send(eq(request), any());
    }

    @Test
    @DisplayName("F-ITG-10 E6 탈퇴 처리 중이면 후순위 이용권도 대기")
    void passOrder() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}");
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash) values('next','user','PASS','ORG','SOURCE','Z',repeat('b',64))")
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values('next','PASS',3,'member','next','WAITING')")
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) select 'next','PASS',3,'member','next',normalized_data from temporary_record where record_id='PASS'")
                .update();
        when(billing.send(anyString(), any())).thenAnswer(i -> {
            transfer.execute("user");
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("successionRequestId", (String) i.getArgument(0))
                    .put("outcome", "WITHDRAWING")
                    .put("withdrawalRequestId", "withdrawal");
            return root;
        });
        transfer.execute("user");
        transfer.execute("user");
        verify(billing).send(anyString(), any());
        assertThat(db.sql("select withdrawal_id from pass_rejection")
                        .query(String.class)
                        .single())
                .isEqualTo("withdrawal");
        assertThat(db.sql("select status from migration_item where item_id='next'")
                        .query(String.class)
                        .single())
                .isEqualTo("WAITING");
    }

    @Test
    @DisplayName("D-ITG-42 정정본의 이미 저장된 이용권을 재전송하지 않는다")
    void existing() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}");
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,responded_at,finalized_at,attempt_no,result_ref,pass_result) values('prior','member','user','PASS','member','PASS',repeat('c',64),'STORED',now(),now(),now(),1,'issued','WAITING')")
                .update();
        transfer.execute("user");
        verifyNoInteractions(billing);
        assertThat(transfer.pendingUsers()).isEmpty();
        assertThat(db.sql("select status from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("D-ITG-58 기한이 지난 미확정 요청을 조회 없이 재전송하지 않는다")
    void expiredUnknown() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        when(mileage.send(anyString(), any())).thenThrow(new IllegalStateException("응답 유실"));
        transfer.execute("user");
        db.sql("update temporary_record set expires_at=now()-interval '1 hour' where import_item_id is not null")
                .update();
        transfer.execute("user");
        verify(mileage, times(1)).send(anyString(), any());
    }

    @Test
    @DisplayName("F-ITG-15 이전 금액의 응답을 복구해도 정정 금액을 지우지 않는다")
    void correctedAfterTimeout() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        when(mileage.send(anyString(), any()))
                .thenThrow(new IllegalStateException("timeout"))
                .thenAnswer(i -> amount(i.getArgument(0), 22));
        transfer.execute("user");
        db.sql("update transfer_request set updated_at=now()-interval '5 minutes' where purpose='WALLET'")
                .update();
        db.sql(
                        "update temporary_record set normalized_data=jsonb_set(normalized_data,'{sourceAmount}',to_jsonb('10'::text)) where import_item_id='WALLET'")
                .update();
        transfer.execute("user");
        assertThat(db.sql("select reason_code from migration_item where status='HELD'")
                        .query(String.class)
                        .single())
                .isEqualTo("ITG_WALLET_HELD");
        assertThat(db.sql("select normalized_data->>'sourceAmount' from temporary_record where import_item_id='WALLET'")
                        .query(String.class)
                        .single())
                .isEqualTo("10");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "HELD,holdReason,UNSUPPORTED_CONDITION,ITG_TERMS_UNSUPPORTED",
        "REJECTED,rejectReason,OWNED_BY_OTHER,ITG_TRANSFER_CONFLICT"
    })
    @DisplayName("F-ITG-10 응답별 사유 필드로 보류를 분류한다")
    void holdFields(String outcome, String field, String reason, String expected) {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}");
        when(billing.send(anyString(), any())).thenAnswer(i -> {
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("successionRequestId", (String) i.getArgument(0))
                    .put("outcome", outcome)
                    .put(field, reason);
            return root;
        });
        transfer.execute("user");
        assertThat(db.sql("select reason_code from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo(expected);
        if (outcome.equals("HELD")) {
            db.sql("update migration_item set status='WAITING',reason_code=null")
                    .update();
            transfer.execute("user");
            assertThat(transfer.pendingUsers()).isEmpty();
            verify(billing).send(anyString(), any());
        }
    }

    @org.junit.jupiter.api.DisplayName("D-RNT-198 대여 이력의 요금 누락과 1년·5년 경계를 판정하고 마지막 제외 건을 정리한다")
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "2022-01-01,0,OLD_RENTAL",
        "2019-01-01,100,OLD_RENTAL",
        "2025-01-01,0,SEND",
        "2024-12-31,1,SEND",
        "2021-01-01,1,SEND",
        "2025-01-01,'',MISSING_FARE"
    })
    void oldRental(String day, String fee, String expected) {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at='2026-01-01T00:00Z'")
                .update();
        item("RENTAL", """
{"bikeNo":"001-000001","rentStationId":"start","returnStationId":"end","startedAt":"2018-01-01T00:00:00Z","endedAt":"%sT01:00:00Z","endReason":"RETURNED","legacyFee":"%s","legacyFeeUnit":"KRW"}
""".formatted(day, fee));
        when(rental.send(anyString(), any())).thenThrow(new IllegalStateException("timeout"));
        transfer.execute("user");
        if (expected.equals("SEND")) {
            verify(rental).send(anyString(), any());
            return;
        }
        assertThat(db.sql("select reason_code from migration_item where status='EXCLUDED'")
                        .query(String.class)
                        .single())
                .isEqualTo(expected);
        assertThat(db.sql("select status from migration_member where member_id='member'")
                        .query(String.class)
                        .single())
                .isEqualTo("COMPLETED");
        assertThat(db.sql("select count(*) from temporary_record where import_item_id='RENTAL'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"22.995,CONFIRMED", "100,HELD"})
    void storedCorrection(String amount, String expected) {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        when(mileage.send(anyString(), any()))
                .thenThrow(new IllegalStateException("timeout"))
                .thenAnswer(i -> amount(i.getArgument(0), 22));
        transfer.execute("user");
        db.sql("update transfer_request set updated_at=now()-interval '5 minutes' where purpose='WALLET'")
                .update();
        db.sql(
                        "update temporary_record set normalized_data=jsonb_set(normalized_data,'{sourceAmount}',to_jsonb('10'::text)) where import_item_id='WALLET'")
                .update();
        transfer.execute("user");
        db.sql("update migration_item set status='WAITING',reason_code=null where import_item_id='WALLET'")
                .update();
        db.sql(
                        "update temporary_record set normalized_data=jsonb_set(normalized_data,'{sourceAmount}',to_jsonb(cast(? as text))) where import_item_id='WALLET'")
                .param(amount)
                .update();
        transfer.execute("user");
        assertThat(db.sql("select status from migration_item where import_item_id='WALLET'")
                        .query(String.class)
                        .single())
                .isEqualTo(expected);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @DisplayName("R-BIL-08 이용권 종료 뒤에도 미확정 요청을 복구하고 다음 이용권을 전송한다")
    void lostPassAfterExpiry(boolean corrected) {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}");
        db.sql(
                        "insert into item_origin(item_id,origin_id,kind,legacy_org_id,source_system_id,source_item_id,first_hash) values('next','user','PASS','ORG','SOURCE','Z',repeat('b',64))")
                .update();
        db.sql(
                        "insert into migration_item(import_item_id,file_id,line_no,member_id,item_id,status) values('next','PASS',3,'member','next','WAITING')")
                .update();
        db.sql(
                        "insert into temporary_record(record_id,file_id,line_no,member_id,import_item_id,normalized_data) select 'next','PASS',3,'member','next',normalized_data from temporary_record where record_id='PASS'")
                .update();

        db.sql("""
update temporary_record set normalized_data=normalized_data || jsonb_build_object('used','true','startedAt',now()-interval '1 day','expiresAt',now()+interval '1 second') where record_id='PASS'
""").update();
        var calls = new java.util.ArrayList<String>();
        when(billing.send(anyString(), any())).thenAnswer(i -> {
            String request = i.getArgument(0);
            calls.add(request);
            if (calls.size() == 1) throw new IllegalStateException("timeout");
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("successionRequestId", request)
                    .put("outcome", "STORED")
                    .put("initialState", !corrected && calls.size() == 2 ? "EXPIRED" : "WAITING")
                    .put("successionId", "pass" + calls.size());
            return root;
        });
        transfer.execute("user");
        assertThat(calls).hasSize(1);
        if (corrected) {
            db.sql("update migration_item set status='HELD', reason_code='ITG_COMPARISON_PENDING' where item_id='PASS'")
                    .update();
            transfer.execute("user");
            transfer.execute("user");
            assertThat(calls).hasSize(2);
            assertThat(calls.getLast()).isNotEqualTo(calls.getFirst());
            assertThat(db.sql("select status from migration_item where item_id='next'")
                            .query(String.class)
                            .single())
                    .isEqualTo("CONFIRMED");
            return;
        }
        db.sql("update transfer_request set updated_at=now()-interval '5 minutes' where purpose='PASS'")
                .update();
        db.sql("update temporary_record set expires_at=now()-interval '1 second' where record_id='PASS'")
                .update();
        transfer.execute("user");
        transfer.execute("user");
        assertThat(calls).hasSize(3);
        assertThat(calls.get(1)).isEqualTo(calls.getFirst());
        assertThat(calls.get(2)).isNotEqualTo(calls.getFirst());
        assertThat(db.sql("select count(*) from migration_item where status='CONFIRMED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    private void assertPaymentFinished() {
        assertThat(db.sql("select status from migration_member where member_id='member'")
                        .query(String.class)
                        .single())
                .isEqualTo("COMPLETED");
        assertThat(db.sql("select count(*) from temporary_record where import_item_id is not null")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-ITG-11 권리가 없는 회원 완료")
    void emptyOrExcluded() {
        assertThat(transfer.pendingUsers()).isEmpty();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        assertThat(transfer.pendingUsers()).containsExactly("user");
        transfer.execute("user");
        transfer.execute("user");
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("F-ITG-11 보류 해소 뒤 제외된 항목의 완료")
    void heldThenExcluded() {
        wallet();
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        db.sql("update migration_item set status='HELD',reason_code='ITG_TRANSFER_TIMEOUT'")
                .update();
        transfer.execute("user");
        assertThat(transfer.pendingUsers()).isEmpty();
        db.sql("update migration_item set status='EXCLUDED',reason_code='ITG_TRANSFER_BLOCKED'")
                .update();
        assertThat(transfer.pendingUsers()).containsExactly("user");
        transfer.execute("user");
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isEqualTo("COMPLETED");
        verifyNoInteractions(mileage);
    }

    @Test
    @DisplayName("D-ITG-42 정정으로 보류된 이용권은 발급하지 않고 정상 마일리지만 반영한다")
    void heldPassAndWallet() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item("PASS", "{}");
        db.sql("update migration_item set status='HELD',reason_code='ITG_TRANSFER_CONFLICT'")
                .update();
        wallet();
        when(mileage.send(anyString(), any())).thenAnswer(i -> amount(i.getArgument(0), 22));
        transfer.execute("user");
        verifyNoInteractions(billing);
        verify(mileage).send(anyString(), any());
        assertThat(db.sql("select status from migration_member")
                        .query(String.class)
                        .single())
                .isNotEqualTo("COMPLETED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "PASS,HELD,ITG_TERMS_UNSUPPORTED,true",
        "RENTAL,RETRY,ITG_RENTAL_COPY_PENDING,true",
        "PASS,HELD,ITG_TRANSFER_RESULT_INVALID,false",
        "RENTAL,UNKNOWN,ITG_TRANSFER_TIMEOUT,false"
    })
    @DisplayName("F-ITG-11 정정본 제외 항목은 미저장이 확인된 이전 요청만 완료를 허용한다")
    void excludedPrior(String kind, String status, String reason, boolean complete) {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        item(kind, "{}");
        db.sql(
                        "insert into transfer_request(request_id,member_id,origin_id,item_id,account_request_id,purpose,request_hash,status,first_sent_at,attempt_no,reason_code,responded_at) values('prior','member','user',?,'member',?,repeat('c',64),?,now(),1,?,case when ?='UNKNOWN' then null else now() end)")
                .params(kind, kind, status, reason, status)
                .update();
        db.sql("update migration_item set status='EXCLUDED',reason_code=?")
                .param(kind.equals("PASS") ? "INACTIVE_PASS" : "RETIRED_BIKE")
                .update();
        transfer.execute("user");
        assertThat(db.sql("select status='COMPLETED' from migration_member")
                        .query(Boolean.class)
                        .single())
                .isEqualTo(complete);
        verifyNoInteractions(billing, rental);
    }
}
