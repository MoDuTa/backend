package com.moduta.account.application.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.moduta.account.config.WithdrawalReplaySettings;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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
        doThrow(new IllegalStateException("receipt=sample-proof, userId=fixture, payload=sample-body"))
                .when(failed)
                .add(argThat(event -> ((tools.jackson.databind.JsonNode) event.payload())
                        .path("withdrawalRequestId")
                        .asString()
                        .equals("r1")));
        verifyFailureLog(worker(completed.plusSeconds(600), failed, true));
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

    private void verifyFailureLog(WithdrawalResultReplays worker) {
        var logger = (Logger) LoggerFactory.getLogger(WithdrawalResultReplays.class);
        var logs = new ListAppender<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        logs.start();
        logger.addAppender(logs);
        String previous = MDC.get(LogContext.BUSINESS_ID);
        try {
            LogContext.businessId("outer-job");
            worker.replayDue();
            assertThat(MDC.get(LogContext.BUSINESS_ID)).isEqualTo("outer-job");
        } finally {
            LogContext.put(LogContext.BUSINESS_ID, previous);
            logger.detachAppender(logs);
            logs.stop();
        }
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getMDCPropertyMap()).containsEntry(LogContext.BUSINESS_ID, "r1");
            assertThat(event.getFormattedMessage()).contains("IllegalStateException");
            assertThat(event.getFormattedMessage() + event.getMDCPropertyMap())
                    .doesNotContain("sample-proof", "fixture", "sample-body", "userId", "withdrawalRequestId");
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getKeyValuePairs()).isNullOrEmpty();
        });
    }

    private int count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Integer.class).single();
    }
}
