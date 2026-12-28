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

    @Autowired
    ReadBikeImport read;

    @MockitoBean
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
}
