package com.moduta.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.integration.application.TransferRights;
import com.moduta.integration.infra.RightsClients.*;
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
class TransferRightsTest {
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
                .put("initialPoints", points)
                .put("userId", "user")
                .put("outcome", "STORED")
                .put("migrationId", "wallet");
        return root;
    }

    @Test
    @DisplayName("계정 연결과 개시 뒤 세 종류의 권리를 한 번씩만 저장하고 임시 본문을 지운다")
    void confirmed() {
        db.sql("update tenant_state set status='ACTIVE',service_opened_at=now()")
                .update();
        wallet();
        item(
                "PASS",
                "{\"passStatus\":\"ACTIVE\",\"productName\":\"정기\",\"minutesPerUse\":\"60\",\"validDays\":\"30\",\"used\":\"false\"}");
        item(
                "RENTAL",
                "{\"bikeNo\":\"001-000001\",\"rentStationId\":\"start\",\"returnStationId\":\"end\",\"startedAt\":\"2026-01-01T00:00:00Z\",\"endedAt\":\"2026-01-01T01:00:00Z\",\"endReason\":\"RETURNED\",\"legacyFee\":\"1200\",\"legacyFeeUnit\":\"KRW\"}");
        when(mileage.send(anyString(), any())).thenAnswer(i -> amount(i.getArgument(0), 22));
        when(billing.send(anyString(), any())).thenAnswer(i -> {
            var root = json.createObjectNode();
            root.putObject("data")
                    .put("successionRequestId", (String) i.getArgument(0))
                    .put("outcome", "STORED")
                    .put("successionId", "issued")
                    .put("initialState", "WAITING");
            return root;
        });
        when(rental.send(any())).thenAnswer(i -> {
            JsonNode body = i.getArgument(0);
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
        verify(rental).send(any());
        verify(mileage).send(anyString(), any());
        verify(billing).send(anyString(), any());
    }

    @Test
    @DisplayName("미개시와 로그인 대기는 모두 전송을 차단한다")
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
    @DisplayName("응답 유실 뒤 기존 번호로 재시도하고 원금 환산 오류는 보류한다")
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
        verify(mileage, times(2)).send(eq(key), any());
        assertThat(db.sql("select status from migration_item")
                        .query(String.class)
                        .single())
                .isEqualTo("HELD");
    }
}
