package com.moduta.account.application.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.moduta.account.config.WithdrawalReplaySettings;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-26 시민 탈퇴 결과 재확인 4단계. 재기동 때 작업기에는 DB에 커밋된 진행 상태만 전달한다. */
@IntegrationTest
@SpringBootTest
class WithdrawalResultReplaysTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JsonMapper json;

    @Autowired
    Outbox outbox;

    private WithdrawalResultReplays worker(Instant now, Outbox target, boolean capture) {
        return new WithdrawalResultReplays(
                new WithdrawalReplaySettings(capture, true), jdbc, tx, () -> now, json, target);
    }

    @Test
    @DisplayName("F-ACC-26 D-ACC-38 재기동한 두 작업기가 밀린 회차를 합치고 앞 요청의 실패가 다음 페이지를 막지 않는다")
    void restart() {
        var completed = Instant.parse("2027-01-02T00:00:00Z");
        jdbc.sql("""
                INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at,session_version)
                VALUES ('fixture','CITIZEN','ACTIVE','fixture','$argon2id$v=19$fixture',now(),1)
                """).update();
        jdbc.sql("""
                INSERT INTO withdrawal_request(withdrawal_id,account_id,receipt_hash,receipt_expires_at,accepted_at,
                    is_forfeit_agreed,consent_scope,status,rental_lock,billing_lock,reject_reason,first_deadline,first_retry_at)
                SELECT 'r'||n,'fixture','h'||n,t+interval '1 day',t-interval '8 seconds',true,'v1',
                    'RESTORED','REJECTED','WAITING','FEE_PENDING',t,t+interval '2 minutes'
                FROM generate_series(1,101) n CROSS JOIN (SELECT ?::timestamptz t) clock
                """).param(Timestamp.from(completed)).update();
        jdbc.sql("""
                INSERT INTO withdrawal_result_replay(withdrawal_id,event_type,occurred_at,payload,next_replay_at)
                SELECT withdrawal_id,'EV-ACC-03',first_deadline,
                       jsonb_build_object('userId',account_id,'withdrawalRequestId',withdrawal_id),
                       first_deadline + interval '10 minutes' FROM withdrawal_request
                """).update();
        var failed = spy(outbox);
        doThrow(new IllegalStateException("fixture"))
                .when(failed)
                .add(argThat(event -> ((tools.jackson.databind.JsonNode) event.payload())
                        .path("withdrawalRequestId")
                        .asString()
                        .equals("r1")));
        worker(completed.plusSeconds(600), failed, true).replayDue();
        assertThat(count("withdrawal_result_replay WHERE last_round=1")).isEqualTo(100);
        assertThat(count("withdrawal_result_replay WHERE last_round=0 AND withdrawal_id='r1'"))
                .isOne();
        var restart = completed.plus(Duration.ofDays(2)).plusSeconds(3600);
        worker(restart, outbox, false).replayDue();
        assertThat(count("outbox_event")).isEqualTo(100);
        assertThat(ConcurrentCalls.twice(() -> {
                    worker(restart, outbox, true).replayDue();
                    return true;
                }))
                .allSatisfy(result -> assertThat(result.error()).isNull());
        assertThat(
                        count(
                                "withdrawal_result_replay WHERE last_round=4 AND next_replay_at=occurred_at+interval '73 hours'"))
                .isEqualTo(101);
        worker(restart, outbox, true).replayDue();
        assertThat(count("outbox_event WHERE event_type='EV-ACC-03'")).isEqualTo(201);
        assertThat(count("outbox_event WHERE payload->>'withdrawalRequestId'='r1'"))
                .isOne();
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }
}
