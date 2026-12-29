package com.moduta.bike;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.bike.application.*;
import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.infra.scheduler.BikeImportSchedule;
import com.moduta.common.testsupport.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class BikeImportIntegrationTest {
    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient db;

    @Autowired
    ProcessBikeImports worker;

    @MockitoSpyBean
    ReadBikeImport read;

    @Autowired
    BikeImportSchedule schedule;

    @MockitoSpyBean
    BikeAssetEvents events;

    static final String JOB = "019b38ab-3ec1-7abc-a123-000000000073";
    static final String PATH = "/internal/bike/import-jobs/" + JOB;

    String batch(int no, int total, int row, int value) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) value;
        return """
 {"stage":"BIKE","submissionId":"019b38ab-3ec1-7abc-a123-000000000072","batchNo":%d,"batchCount":%d,
 "rows":[{"rowNo":%d,"sourceKey":"B%d","bikeType":"STANDARD","devicePublicKey":"%s"}]}
 """.formatted(no, total, row, row, Base64.getEncoder().encodeToString(bytes));
    }

    ResultActions send(String json, int no) throws Exception {
        return mvc.perform(post(PATH + "/batches")
                .with(fromService(INTEGRATION, SEOUL))
                .header("Idempotency-Key", JOB + ":BIKE:batch:" + no)
                .contentType("application/json")
                .content(json));
    }

    ResultActions resume(int seq, String refs) throws Exception {
        return mvc.perform(post(PATH + "/resumptions")
                .with(fromService(INTEGRATION, SEOUL))
                .header("Idempotency-Key", JOB + ":BIKE:resume:" + seq)
                .contentType("application/json")
                .content("""
 {"stage":"BIKE","resumeSeq":%d,"sourceKeys":[%s]}
 """.formatted(seq, refs)));
    }

    int count(String table) {
        return db.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private void conflictingRows() throws Exception {
        send(batch(1, 2, 2, 1), 1).andExpect(status().isAccepted());
        send(batch(2, 2, 3, 1), 2).andExpect(status().isAccepted());
        worker.execute();
        assertThat(read.execute(JOB, null).data().rows().getLast().failureReason())
                .isEqualTo("BIK_PUBLIC_KEY_CONFLICT");
    }

    @Test
    @DisplayName("F-BIK-07 직전 키 만료 후 충돌 행만 재개하면 등록에 성공한다")
    void resumeAfterExpiry() throws Exception {
        conflictingRows();
        db.sql("""
                update device_binding set key_state='PREVIOUS', bound_at=now()-interval '2 days',
                unbound_at=now()-interval '24 hours', expires_at=now()
                """).update();
        resume(1, "\"B3\"").andExpect(status().isAccepted());
        worker.execute();
        assertThat(read.execute(JOB, null).data().rows().getLast().status()).isEqualTo("SUCCEEDED");
        assertThat(count("bike")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIK-07 분실로 폐기한 키는 재개해도 등록하지 않는다")
    void revokedKey() throws Exception {
        conflictingRows();
        db.sql("""
                update device_binding set key_state='RETIRED', public_key=null, unbound_at=now(),
                revoked_at=now(), revocation_reason='LOST'
                """).update();
        resume(1, "\"B3\"").andExpect(status().isAccepted());
        worker.execute();
        assertThat(read.execute(JOB, null).data().rows().getLast().failureReason())
                .isEqualTo("BIK_ROW_KEY_REVOKED");
        assertThat(count("bike")).isOne();
    }

    @Test
    @DisplayName("F-BIK-07 5천 행 경계에서 페이지를 나누고 대량 재개 후 이전 커서를 거절한다")
    void changedCursor() throws Exception {
        var rows = new StringJoiner(",");
        var refs = new StringJoiner(",");
        for (int n = 2; n <= 5001; n++) {
            String body = batch(1, 2, n, 1);
            rows.add(body.substring(body.indexOf('[') + 1, body.lastIndexOf(']')));
            refs.add("\"B" + n + "\"");
        }
        String first = batch(1, 2, 2, 1);
        send(first.substring(0, first.indexOf('[') + 1) + rows + "]}", 1).andExpect(status().isAccepted());
        send(batch(2, 2, 5002, 1), 2).andExpect(status().isAccepted());
        db.sql("""
                update bike_import_attempt set attempt_status='FAILED', started_at=now(),
                finished_at=now(), failure_reason='BIK_PUBLIC_KEY_CONFLICT'
                """).update();
        var page = read.execute(JOB, null);
        assertThat(page.data().rows()).hasSize(5000);
        var cursor = page.page().nextCursor();
        assertThat(read.execute(JOB, cursor).data().rows())
                .extracting(ReadBikeImport.Row::rowNo)
                .containsExactly(5002);
        resume(1, refs.toString()).andExpect(status().isAccepted());
        assertThat(count("bike_import_attempt where resume_seq=1")).isEqualTo(5000);
        mvc.perform(get(PATH + "/results")
                        .param("stage", "BIKE")
                        .param("cursor", cursor)
                        .with(fromService(INTEGRATION, SEOUL)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BIK_RESULT_CHANGED"));
    }

    @Test
    @DisplayName("F-BIK-07 묶음 누락과 재전송, 다른 내용 거절 및 중복 키 재개")
    void batches() throws Exception {
        send(batch(1, 2, 2, 1), 1).andExpect(status().isAccepted());
        worker.execute();
        assertThat(read.execute(JOB, null).data().missingBatchNos()).containsExactly(2);
        assertThat(count("bike")).isZero();
        send(batch(2, 2, 2, 1), 2).andExpect(status().isConflict());
        send(batch(2, 2, 3, 1), 2).andExpect(status().isAccepted());
        worker.execute();
        send(batch(1, 2, 2, 1), 1).andExpect(status().isAccepted());
        send(batch(1, 2, 2, 2), 1).andExpect(status().isConflict());
        assertThat(count("bike")).isOne();
        assertThat(count("device_binding")).isOne();
        var rows = read.execute(JOB, null).data().rows();
        assertThat(rows.getLast().failureReason()).isEqualTo("BIK_PUBLIC_KEY_CONFLICT");
        resume(1, "\"B3\",\"B2\"").andExpect(status().isConflict());
        assertThat(count("bike_import_attempt")).isEqualTo(2);
        resume(3, "\"B3\"").andExpect(status().isAccepted());
        resume(3, "\"B3\"").andExpect(status().isAccepted());
        resume(2, "\"B3\"").andExpect(jsonPath("$.data.accepted").value(false));
        worker.execute();
        assertThat(count("bike_import_attempt")).isEqualTo(3);
        assertThat(count("bike")).isOne();
    }

    @Test
    @DisplayName("F-BIK-07 실제 종료 뒤 접수 완료분의 신규 쓰기 차단")
    void blocked() throws Exception {
        send(batch(1, 1, 2, 1), 1).andExpect(status().isAccepted());
        db.sql(
                        "insert into tenant_snapshot(current_status,is_registration_allowed,applied_no,applied_at,latest_change_no) values('ENDED',false,5,now(),5)")
                .update();
        db.sql(
                        "insert into registration_block(singleton_id,end_applied_no,ended_at,blocked_at) values(1,5,now(),now())")
                .update();
        worker.execute();
        var result = read.execute(JOB, null).data();
        assertThat(result.writesBlocked()).isTrue();
        assertThat(result.stageNotRegistered()).isTrue();
        assertThat(result.rows().getFirst().notRegistered()).isTrue();
        assertThat(count("bike")).isZero();
    }

    @Test
    @DisplayName("F-BIK-07 발송 기록 실패 시 자산과 연결을 롤백하고 보류 행만 복구")
    void rollback() throws Exception {
        doThrow(new IllegalStateException()).doCallRealMethod().when(events).imported(anyString(), any());
        send(batch(1, 1, 2, 1), 1).andExpect(status().isAccepted());
        worker.execute();
        assertThat(count("bike")).isZero();
        assertThat(count("device_binding")).isZero();
        assertThat(read.execute(JOB, null).data().rows().getFirst().status()).isEqualTo("HELD");
        worker.execute();
        assertThat(count("bike")).isOne();
        assertThat(count("device_binding")).isOne();
    }

    @Test
    @DisplayName("F-BIK-07 잘못된 원본 행과 다른 서비스 요청을 거절한다")
    void invalid() throws Exception {
        send(batch(1, 1, 1, 1), 1).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "/results").param("stage", "BIKE").with(fromService(RENTAL_REGIONAL, SEOUL)))
                .andExpect(status().isForbidden());
        assertThat(count("bike_import_job")).isZero();
    }

    @Test
    @DisplayName("F-BIK-07 동일 묶음 동시 접수와 병렬 처리에도 한 번만 등록한다")
    void concurrent() throws Exception {
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Integer> request = () -> {
                gate.await(10, java.util.concurrent.TimeUnit.SECONDS);
                return send(batch(1, 1, 2, 1), 1).andReturn().getResponse().getStatus();
            };
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(first.get()).isEqualTo(202);
            assertThat(second.get()).isEqualTo(202);
            var one = pool.submit(worker::execute);
            var two = pool.submit(worker::execute);
            one.get();
            two.get();
        }
        assertThat(count("bike_import_attempt")).isOne();
        assertThat(count("bike")).isOne();
        assertThat(count("device_binding")).isOne();
        assertThat(count("outbox_event where event_type='EV-BIK-01'")).isOne();
    }

    @MockitoBean
    com.moduta.bike.application.port.TenantSource source;

    @MockitoSpyBean
    com.moduta.bike.domain.copy.TenantBikeRepository states;

    @MockitoSpyBean
    ReceiveBikeImport receive;

    @Autowired
    tools.jackson.databind.json.JsonMapper json;

    @Test
    @DisplayName("F-BIK-07 재기동 후 대조 실패와 오래된 원본은 대기하고 종료를 복원한 뒤 등록을 차단한다")
    void restoreBeforeWriting() throws Exception {
        send(batch(1, 1, 2, 1), 1).andExpect(status().isAccepted());
        db.sql("""
                insert into tenant_snapshot(current_status,is_registration_allowed,applied_no,applied_at,latest_change_no)
                values('ACTIVE',true,3,now(),3)
                """).update();
        var stale = json.readTree("""
                {"tenantId":"001","operationStatus":"ACTIVE","appliedNo":2,"latestChangeNo":2,
                 "appliedAt":"2026-12-22T09:00:00Z","checkedAt":"2026-12-23T10:00:00Z",
                 "flags":{"isAssetRegistrationAllowed":true}}
                """);
        var ended = json.readTree("""
                {"tenantId":"001","operationStatus":"ENDED","appliedNo":4,"latestChangeNo":4,
                 "appliedAt":"2026-12-23T09:00:00Z","checkedAt":"2026-12-23T10:00:00Z",
                 "flags":{"isAssetRegistrationAllowed":false},"endedAt":"2026-12-23T09:00:00Z","terminationType":"NORMAL"}
                """);
        when(source.status()).thenThrow(new IllegalStateException("timeout")).thenReturn(stale, ended);
        schedule.execute();
        schedule.execute();
        assertThat(count("bike_import_attempt where attempt_status='QUEUED'")).isOne();
        schedule.execute();
        verify(source, times(3)).status();
        assertThat(count("registration_block")).isOne();
        assertThat(count("bike_import_attempt where attempt_status='BLOCKED'")).isOne();
        assertThat(count("bike")).isZero();
        assertThat(count("device_binding")).isZero();
        assertThat(count("outbox_event where event_type='EV-BIK-01'")).isZero();
    }

    @Test
    @DisplayName("API-BIK-13·14·15 트랜잭션 시작 실패는 모두 503을 반환한다")
    void unavailable() throws Exception {
        var failure = new org.springframework.transaction.CannotCreateTransactionException("connection unavailable");
        doThrow(failure).when(receive).execute(anyString(), anyString(), any(), anyBoolean());
        doThrow(failure).when(read).execute(eq(JOB), isNull());
        send(batch(1, 1, 2, 1), 1)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_IMPORT_UNAVAILABLE"));
        resume(1, "\"B2\"")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_IMPORT_UNAVAILABLE"));
        mvc.perform(get(PATH + "/results").param("stage", "BIKE").with(fromService(INTEGRATION, SEOUL)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("BIK_IMPORT_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-BIK-07 한 행 발송 기록 실패가 같은 회차의 다른 행을 막지 않는다")
    void isolatedFailure() throws Exception {
        send(batch(1, 2, 2, 1), 1).andExpect(status().isAccepted());
        send(batch(2, 2, 3, 2), 2).andExpect(status().isAccepted());
        doThrow(new IllegalStateException()).doCallRealMethod().when(events).imported(anyString(), any());
        worker.execute();
        assertThat(count("bike_import_attempt where attempt_status='HELD'")).isOne();
        assertThat(count("bike_import_attempt where attempt_status='SUCCEEDED'"))
                .isOne();
        worker.execute();
        assertThat(count("bike")).isEqualTo(2);
        assertThat(count("device_binding")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-BIK-07 차단 이력을 읽지 못하면 같은 회차의 나머지 등록을 중지한다")
    void stopOnUnknownBlock() throws Exception {
        send(batch(1, 2, 2, 1), 1).andExpect(status().isAccepted());
        send(batch(2, 2, 3, 2), 2).andExpect(status().isAccepted());
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("block"))
                .doCallRealMethod()
                .when(states)
                .blocked();
        worker.execute();
        assertThat(count("bike")).isZero();
        assertThat(count("bike_import_attempt where attempt_status='QUEUED'")).isOne();
        worker.execute();
        assertThat(count("bike")).isEqualTo(2);
    }
}
