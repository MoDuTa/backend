package com.moduta.tenant;

import static com.moduta.common.core.http.ModutaHeaders.REQUEST_ID;
import static com.moduta.common.core.service.ServiceModule.INFRA;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static com.moduta.tenant.RentalHandoverCheckTest.DATA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.RedisTestConfiguration;
import com.moduta.tenant.api.internal.RentalRefreshAfterResponse;
import com.moduta.tenant.domain.tenant.GatewayVerificationEvidence;
import com.moduta.tenant.infra.client.RentalHandoverClient;
import jakarta.servlet.ServletRequestEvent;
import java.time.*;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인 · API-TNT-35 Gateway 검증 상태 조회 */
@SpringBootTest
@IntegrationTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class GatewayVerificationIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    RentalRefreshAfterResponse listener;

    @MockitoBean
    RentalHandoverClient rental;

    @MockitoSpyBean
    GatewayVerificationEvidence evidence;

    @Autowired
    TransactionTemplate transactions;

    @BeforeEach
    void seed() {
        transactions.executeWithoutResult(s -> {
            jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status,latest_status_change_no)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',2),
                       ('002','B','200',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED',2)
                """).update();
            jdbc.sql("""
                INSERT INTO operation_history(history_id,tenant_id,operation_type,actor_role,change_no,document_no,received_on)
                OVERRIDING SYSTEM VALUE VALUES (13,'001','REGISTER','SYSTEM',1,'DOC-1',current_date),
                                               (14,'002','REGISTER','SYSTEM',1,'DOC-2',current_date)
                """).update();
            jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                VALUES (13,'001',1,null,'REGISTERED',now()), (14,'002',1,null,'REGISTERED',now())
                """).update();
            jdbc.sql("""
                INSERT INTO status_reservation(tenant_id,reservation_no,target_status,status,effective_at,requested_by,reason)
                VALUES ('001',2,'ENDED','RESERVED',now(),'central','종료'),('002',2,'ENDED','RESERVED',now(),'central','종료')
                """).update();
            jdbc.sql("UPDATE status_reservation SET status='APPLIED',closed_change_no=3")
                    .update();
            jdbc.sql("""
                INSERT INTO operation_history(history_id,tenant_id,operation_type,actor_role,reservation_no,change_no)
                OVERRIDING SYSTEM VALUE VALUES (11,'001','APPLY','SYSTEM',2,3),(12,'002','APPLY','SYSTEM',2,3)
                """).update();
            jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,previous_applied_no,operation_status,applied_at)
                VALUES (11,'001',3,1,'ENDED',now()), (12,'002',3,1,'ENDED',now())
                """).update();
            jdbc.sql("""
                UPDATE tenant SET operation_status='ENDED',ended_at=now(),cleanup_completed_at=now(),termination_type='NORMAL',
                  status_actor_role='CENTRAL_MASTER',status_reason='종료',latest_status_change_no=3,applied_status_change_no=3
                """).update();
        });
    }

    private void checked(boolean linked, boolean viewable, int count, int citizen) {
        jdbc.sql("""
            INSERT INTO rental_handover_check(history_id,tenant_id,end_applied_no,attempt_no,attempt_started_at,status,
              rental_checked_at,verify_round,is_passed,verified_at,source_count,received_count,missing_count,mismatch_count,
              query_results,is_switched,switched_at,has_linked_rides,has_viewable_rides)
            VALUES (11,'001',3,1,now(),'CHECKED',now(),1,true,now()-interval '1 hour',?,?,0,0,
              jsonb_build_object('citizen',jsonb_build_object('checkedCount',?,'isSuccess',true),
                  'tenantAdmin',jsonb_build_object('checkedCount',?,'isSuccess',true),
                  'centralAdmin',jsonb_build_object('checkedCount',?,'isSuccess',true)),
              true,now()-interval '30 minutes',?,?)
            """)
                .params(count, count, citizen, count, count, linked, viewable)
                .update();
    }

    private ResultActions request(String id) throws Exception {
        return mvc.perform(get("/internal/tenant/tenants/{id}/gateway-verification", id)
                .with(fromService(INFRA).header(REQUEST_ID, "verification-474")));
    }

    private JsonNode data(MvcResult result) throws Exception {
        var body = json.readTree(result.getResponse().getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactly("data");
        var data = body.get("data");
        assertThat(data.propertyNames())
                .containsExactlyInAnyOrder(
                        "tenantId",
                        "endAppliedNo",
                        "verifyRound",
                        "verificationType",
                        "hasLinkedRides",
                        "hasViewableRides",
                        "historyAccessChanged",
                        "affectedEvidenceId",
                        "deploymentEvidenceId",
                        "rentalCheckedAt",
                        "checkedAt");
        assertThat(data.get("tenantId").stringValue()).isEqualTo("001");
        assertThat(data.get("checkedAt").stringValue()).endsWith("+09:00");
        assertThat(data.get("deploymentEvidenceId").isNull()).isTrue();
        return data;
    }

    private JsonNode read() throws Exception {
        return data(request("001").andExpect(status().isOk()).andReturn());
    }

    @Test
    @DisplayName("API-TNT-35 형식 오류와 미등록, 증빙 조회 장애를 기록 없음과 구분하고 재시도하지 않는다")
    void errors() throws Exception {
        request("000")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TNT_INVALID_INPUT"));
        request("003")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TNT_TENANT_NOT_FOUND"));
        checked(true, true, 1, 1);
        doThrow(new DataAccessResourceFailureException("unavailable"))
                .when(evidence)
                .latest("001", 3, 1);
        request("001")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("TNT_SOURCE_UNAVAILABLE"));
        verify(evidence).latest("001", 3, 1);
        verifyNoInteractions(rental);
    }

    @Test
    @DisplayName("API-TNT-35 등록 취소만으로 미배포나 0건을 인정하지 않고 응답이 끝난 뒤 갱신해 다음 GET에 반영한다")
    void afterResponse() throws Exception {
        jdbc.sql(
                        "UPDATE tenant SET termination_type='CANCEL_REGISTRATION',deployment_status='FAILED',master_issuance_status='NOT_ISSUED' WHERE tenant_id='001'")
                .update();
        when(rental.current("001")).thenReturn(ApiResponse.of(json.readTree(DATA)));
        doReturn(List.of()).when(evidence).latest("001", 3, 1);
        var first = request("001").andExpect(status().isOk()).andReturn();
        var before = data(first);
        assertThat(before.get("endAppliedNo").intValue()).isEqualTo(3);
        for (String field : before.propertyNames()) {
            if (!List.of("tenantId", "endAppliedNo", "checkedAt").contains(field))
                assertThat(before.get(field).isNull()).as(field).isTrue();
        }
        verifyNoInteractions(rental);
        var req = first.getRequest();
        listener.requestDestroyed(new ServletRequestEvent(req.getServletContext(), req));
        Awaitility.await()
                .atMost(Duration.ofSeconds(6))
                .until(() -> jdbc.sql(
                                "SELECT EXISTS(SELECT FROM rental_handover_check WHERE history_id=11 AND status='CHECKED')")
                        .query(Boolean.class)
                        .single());
        var next = read();
        assertThat(next.get("verificationType").stringValue()).isEqualTo("WITH_HISTORY");
        verify(rental).current("001");
    }

    @ParameterizedTest
    @CsvSource({
        "true,true,1,1,WITH_HISTORY",
        "true,false,1,1,EXPIRED_ONLY",
        "false,false,1,0,WITHDRAWN_ONLY",
        "false,false,0,0,ZERO_HISTORY"
    })
    @DisplayName("API-TNT-35 검증과 전환을 마친 첫 차수에서 네 유형을 구분하고 변경 없음과 명시적 null을 답한다")
    void first(boolean linked, boolean viewable, int count, int citizen, String type) throws Exception {
        checked(linked, viewable, count, citizen);
        doReturn(List.of()).when(evidence).latest("001", 3, 1);
        var result = read();
        assertThat(result.get("verificationType").stringValue()).isEqualTo(type);
        assertThat(result.get("verifyRound").intValue()).isOne();
        assertThat(result.get("hasLinkedRides")).isEqualTo(json.valueToTree(linked));
        assertThat(result.get("hasViewableRides")).isEqualTo(json.valueToTree(viewable));
        assertThat(result.get("historyAccessChanged")).isEqualTo(json.valueToTree(false));
        assertThat(result.get("affectedEvidenceId").isNull()).isTrue();
        assertThat(result.get("rentalCheckedAt").stringValue()).endsWith("+09:00");
        assertThat(OffsetDateTime.parse(result.get("rentalCheckedAt").stringValue()))
                .isBeforeOrEqualTo(OffsetDateTime.parse(result.get("checkedAt").stringValue()));
        verifyNoInteractions(rental);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CHECKING", "INVALID", "NO_RECORD", "MISMATCH", "EXPIRED"})
    @DisplayName("API-TNT-35 최근 실패·확인 중·누락·불일치·만료 시 마지막 정상 확인은 표시만 한다")
    void hold(String status) throws Exception {
        checked(true, false, 1, 1);
        if ("EXPIRED".equals(status))
            jdbc.sql("UPDATE rental_handover_check SET rental_checked_at=now()-interval '11 minutes'")
                    .update();
        else jdbc.sql("UPDATE rental_handover_check SET status=?").param(status).update();
        var response = request("001").andExpect(status().isOk()).andReturn();
        var result = data(response);
        var last = jdbc.sql("SELECT rental_checked_at FROM rental_handover_check")
                .query(OffsetDateTime.class)
                .single();
        assertThat(OffsetDateTime.parse(result.get("rentalCheckedAt").stringValue())
                        .toInstant())
                .isEqualTo(last.toInstant());
        assertThat(result.get("hasLinkedRides")).isEqualTo(json.valueToTree(true));
        assertThat(result.get("hasViewableRides")).isEqualTo(json.valueToTree(false));
        assertThat(result.get("verificationType").isNull()).isTrue();
        assertThat(result.get("historyAccessChanged").isNull()).isTrue();
        assertThat(result.get("affectedEvidenceId").isNull()).isTrue();
        verifyNoInteractions(rental, evidence);
        if (status.equals("FAILED") || status.equals("EXPIRED")) {
            when(rental.current("001"))
                    .thenReturn(ApiResponse.of(json.readTree(DATA.replace("Round\":1", "Round\":2"))));
            var req = response.getRequest();
            listener.requestDestroyed(new ServletRequestEvent(req.getServletContext(), req));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(6))
                    .until(() -> jdbc.sql(
                                    "SELECT EXISTS(SELECT FROM rental_handover_check WHERE history_id=11 AND verify_round=2 AND status='CHECKED')")
                            .query(Boolean.class)
                            .single());
            verify(rental).current("001");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TIE", "FUTURE", "CONFLICT", "LATER", "BEFORE_SWITCH"})
    @DisplayName("API-TNT-35 최신 증빙이 동시각이거나 유형·시각이 모순이면 무효화 대상을 추측하지 않는다")
    void uncertain(String reason) throws Exception {
        checked(true, false, 1, 1);
        var at = jdbc.sql("SELECT rental_checked_at FROM rental_handover_check")
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
        var latest = new GatewayVerificationEvidence.Completion(
                "A",
                reason.equals("CONFLICT") ? "ZERO_HISTORY" : "WITH_HISTORY",
                switch (reason) {
                    case "FUTURE" -> at.plusSeconds(3600);
                    case "LATER" -> at.plusNanos(1000);
                    default -> at.minusSeconds(1);
                },
                at.minusSeconds(reason.equals("BEFORE_SWITCH") ? 1801 : 5));
        var other =
                new GatewayVerificationEvidence.Completion("B", "WITH_HISTORY", at.minusSeconds(1), at.minusSeconds(3));
        doReturn(reason.equals("TIE") ? List.of(latest, other) : List.of(latest))
                .when(evidence)
                .latest("001", 3, 1);
        var result = read();
        assertThat(result.get("verificationType").isNull()).isTrue();
        assertThat(result.get("historyAccessChanged").isNull()).isTrue();
        assertThat(result.get("affectedEvidenceId").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNSWITCHED", "INVALIDATED", "LAST_LINK_LOST", "ADMIN_FAILED", "SCOPE_CHANGED"})
    @DisplayName("API-TNT-35 미전환·무효 차수·마지막 연결 소멸·관리자 검증 실패·종료 변경은 판정을 보류한다")
    void unusable(String reason) throws Exception {
        checked(false, false, 1, "LAST_LINK_LOST".equals(reason) ? 1 : 0);
        switch (reason) {
            case "UNSWITCHED" ->
                jdbc.sql("UPDATE rental_handover_check SET is_switched=false,switched_at=null")
                        .update();
            case "INVALIDATED" ->
                jdbc.sql(
                                "UPDATE rental_handover_check SET is_switched=false,switched_at=null,invalidated_at=rental_checked_at")
                        .update();
            case "ADMIN_FAILED" ->
                jdbc.sql(
                                "UPDATE rental_handover_check SET query_results=jsonb_set(query_results,'{tenantAdmin,isSuccess}','false')")
                        .update();
            case "SCOPE_CHANGED" ->
                jdbc.sql("UPDATE tenant SET applied_status_change_no=2 WHERE tenant_id='001'")
                        .update();
        }
        var result = read();
        assertThat(result.get("verificationType").isNull()).isTrue();
        assertThat(result.get("historyAccessChanged").isNull()).isTrue();
        if ("SCOPE_CHANGED".equals(reason)) {
            assertThat(result.get("endAppliedNo").isNull()).isTrue();
            assertThat(result.get("rentalCheckedAt").isNull()).isTrue();
        }
        verifyNoInteractions(rental, evidence);
    }

    @Test
    @DisplayName("API-TNT-35 다른 지자체·종료·차수와 무효 증빙을 제외하고 교체한 증빙만 무효화 대상으로 알린다")
    void replaced() throws Exception {
        checked(true, false, 1, 1);
        var manager = transactions.getTransactionManager();
        var transaction = manager.getTransaction(TransactionDefinition.withDefaults());
        try {
            compareEvidence();
        } finally {
            // 공통 시험 정리가 다른 연결에서 테이블을 비우기 전에 임시 뷰와 잠금을 반환한다.
            manager.rollback(transaction);
        }
    }

    private void compareEvidence() throws Exception {
        // #261과 별개로 조회 SQL을 시험한다. 이 트랜잭션의 연결에서만 보이는 읽기 전용 자료다.
        jdbc.sql("""
            CREATE TEMP VIEW gateway_evidence AS
            SELECT v.*, jsonb_build_array(jsonb_build_object('checkedAt',now()-interval '5 minutes'),
              jsonb_build_object('checkedAt',now()-interval '4 minutes')) AS gateway_results FROM (
            VALUES (12,1,'other','WITH_HISTORY',now(),null),
                   (13,1,'previous','WITH_HISTORY',now(),null),
                   (11,2,'round','WITH_HISTORY',now(),null),
                   (11,1,'invalid','WITH_HISTORY',now(),now()),
                   (11,1,'B','WITH_HISTORY',now()-interval '2 minutes',null),
                   (11,1,'A','WITH_HISTORY',now()-interval '3 minutes',null)
            ) v(history_id,verify_round,evidence_id,verification_type,verified_at,invalidated_at)
            """).update();
        var changed = read();
        assertThat(changed.get("verificationType").stringValue()).isEqualTo("EXPIRED_ONLY");
        assertThat(changed.get("historyAccessChanged")).isEqualTo(json.valueToTree(true));
        assertThat(changed.get("affectedEvidenceId").stringValue()).isEqualTo("B");
        jdbc.sql("""
            CREATE OR REPLACE TEMP VIEW gateway_evidence AS
            SELECT v.*, jsonb_build_array(jsonb_build_object('checkedAt',now()-interval '5 minutes'),
              jsonb_build_object('checkedAt',now()-interval '4 minutes')) AS gateway_results FROM (
            VALUES (11,1,'C','EXPIRED_ONLY',now(),null::timestamptz),
                   (11,1,'B','WITH_HISTORY',now()-interval '2 minutes',now())
            ) v(history_id,verify_round,evidence_id,verification_type,verified_at,invalidated_at)
            """).update();
        var replaced = read();
        assertThat(replaced.get("historyAccessChanged")).isEqualTo(json.valueToTree(false));
        assertThat(replaced.get("affectedEvidenceId").isNull()).isTrue();
        verifyNoInteractions(rental);
    }
}
