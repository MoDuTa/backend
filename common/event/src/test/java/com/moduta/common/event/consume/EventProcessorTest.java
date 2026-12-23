package com.moduta.common.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.FixedErrorCode;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.probe.EventTestApplication;
import com.moduta.common.event.probe.EventTestApplication.ProbeHandler;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.persistence.cleanup.ExpiredRows;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest(
        classes = EventTestApplication.class,
        properties = {
            "moduta.service-name=station",
            "moduta.scope=REGION",
            "moduta.tenant-id=001",
            "moduta.processed-event.enabled=true",
            // 서비스가 API 입력을 엄격하게 받도록 바꿔도 이벤트는 모르는 필드를 무시해야 한다
            "spring.jackson.deserialization.fail-on-unknown-properties=true"
        })
class EventProcessorTest {

    @Autowired
    ProbeHandler handler;

    @Autowired
    EventProcessor events;

    @Autowired
    ExpiredRows expiredRows;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @BeforeEach
    void reset() {
        handler.received.clear();
        handler.work = probe -> {};
    }

    private static EventEnvelope probed(String tenantId) {
        return EventEnvelopes.of("EV-PRB-01", tenantId, "{\"name\":\"a\",\"amount\":1.10,\"added\":\"모르는 필드\"}");
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @Test
    @DisplayName("규격 4.3 같은 이벤트가 두 번 와도 한 번만 처리한다. 모르는 필드는 무시한다")
    void processesOnce() {
        EventEnvelope event = probed("001");

        handler.handle(event);
        handler.handle(event);

        assertThat(count("probe")).isEqualTo(1);
        assertThat(handler.received)
                .singleElement()
                .satisfies(probe -> assertThat(probe.amount()).isEqualByComparingTo(new BigDecimal("1.10")));
    }

    @Test
    @DisplayName("규격 4.3 두 pod가 같은 이벤트를 함께 받아도 한 번만 처리한다")
    void processesOnceTogether() {
        EventEnvelope event = probed("001");
        Callable<Boolean> handle = () -> {
            handler.handle(event);
            return true;
        };

        assertThat(ConcurrentCalls.twice(handle))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("규격 4.3 다른 지자체의 이벤트는 버리고, 지자체 번호가 없는 이벤트는 받는다")
    void dropsOtherTenants() {
        handler.handle(probed("002"));
        assertThat(count("probe")).isZero();
        assertThat(count("processed_event")).isZero();

        handler.handle(probed(null));
        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("설계 4.11 업무 거절은 업무 변경을 되돌리고 처리한 것으로 끝낸다")
    void finishesRejectedEvent() {
        handler.work = probe -> {
            throw new BusinessException(EventTestApplication.REJECTED);
        };
        EventEnvelope event = probed("001");

        handler.handle(event);
        handler.handle(event);

        assertThat(count("probe")).isZero();
        assertThat(count("processed_event")).isEqualTo(1);
        assertThat(handler.received).hasSize(1);
    }

    @Test
    @DisplayName("설계 4.11 한 pod가 거절을 기록하기 전에 다른 pod가 같은 이벤트를 받아 처리해도 업무는 한 번만 반영된다")
    void appliesOnceWhenRejectedElsewhere() {
        EventEnvelope event = probed("001");
        AtomicInteger calls = new AtomicInteger();
        handler.work = probe -> {
            if (calls.incrementAndGet() == 1) {
                afterRollback(() -> handler.handle(event));
                throw new BusinessException(EventTestApplication.REJECTED);
            }
        };

        handler.handle(event);

        // 거절한 쪽의 변경은 되돌려지고, 다른 pod가 다시 판정한 것만 남는다
        assertThat(calls).hasValue(2);
        assertThat(count("probe")).isEqualTo(1);
        assertThat(count("processed_event")).isEqualTo(1);

        handler.handle(event);
        assertThat(calls).hasValue(2);
    }

    /** 지금 트랜잭션을 되돌린 바로 뒤, 거절을 기록하기 전에 다른 pod가 하는 일을 끼워 넣는다. */
    private static void afterRollback(Runnable otherPod) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                // 다른 pod처럼 다른 접속을 쓰도록 스레드를 나눈다
                CompletableFuture.runAsync(otherPod).join();
            }
        });
    }

    @Test
    @DisplayName("설계 4.11 다른 pod의 거절 기록이 끝나기를 기다리던 pod는 업무를 판정하지 않고 끝낸다")
    void skipsWhenRejectionIsRecordedFirst() {
        EventEnvelope event = probed("001");
        AtomicReference<CompletableFuture<Void>> waiting = new AtomicReference<>();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 다른 pod가 거절을 되돌린 뒤 처리 기록만 남기는 트랜잭션
            jdbc.sql("INSERT INTO processed_event (event_id, event_type, processed_at) VALUES (?, ?, now())")
                    .param(event.eventId())
                    .param(event.eventType())
                    .update();
            waiting.set(CompletableFuture.runAsync(() -> handler.handle(event)));
            await().atMost(Duration.ofSeconds(10)).until(() -> waitingForRecord() == 1);
        });
        assertThat(waiting.get()).succeedsWithin(Duration.ofSeconds(10));

        assertThat(handler.received).isEmpty();
        assertThat(count("probe")).isZero();
        assertThat(count("processed_event")).isEqualTo(1);
    }

    /** 같은 이벤트의 처리 기록이 끝나기를 기다리는 접속 수 */
    private int waitingForRecord() {
        return jdbc.sql("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE usename = current_user AND wait_event_type = 'Lock' AND query LIKE '%INSERT INTO processed_event%'
                        """).query(Integer.class).single();
    }

    record Fee(int amount) {}

    @Test
    @DisplayName("규격 1장 정수로 받는 금액에 소수가 오면 버림하지 않고 형식 오류로 본다")
    void refusesFractionalInteger() {
        EventType<Fee> feeConfirmed = new EventType<>("EV-PRB-01", 1, Fee.class);
        List<Fee> fees = new ArrayList<>();

        events.process(EventEnvelopes.of("EV-PRB-01", "001", "{\"amount\":1000}"), feeConfirmed, fees::add);
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> events.process(
                        EventEnvelopes.of("EV-PRB-01", "001", "{\"amount\":1000.9}"), feeConfirmed, fees::add));

        assertThat(fees).containsExactly(new Fee(1000));
    }

    @Test
    @DisplayName("설계 4.11 그 밖의 실패와 5xx 거절은 기록 없이 다시 던져, 다시 오면 처리한다")
    void rethrowsFailure() {
        EventEnvelope event = probed("001");
        handler.work = probe -> {
            throw new IllegalStateException("DB가 잠깐 안 됨");
        };
        assertThatIllegalStateException().isThrownBy(() -> handler.handle(event));
        handler.work = probe -> {
            throw new BusinessException(new FixedErrorCode("PRB_UNAVAILABLE", 503, "잠시 뒤", false));
        };
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> handler.handle(event));
        assertThat(count("processed_event")).isZero();

        handler.work = probe -> {};
        handler.handle(event);
        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("설계 4.12 모르는 종류나 읽지 못하는 내용은 재시도하지 않는 예외로 알린다")
    void rejectsUnreadableEvent() {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> handler.handle(EventEnvelopes.of("EV-PRB-99", "001", "{}")));
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> handler.handle(EventEnvelopes.of("EV-PRB-01", "001", "{\"amount\":\"글자\"}")))
                // 받은 값에는 개인정보가 있을 수 있어 로그에 남을 문구에는 자리만 둔다
                .withMessageContaining("amount")
                .withMessageNotContaining("글자")
                .withNoCause();
        assertThatIllegalArgumentException().isThrownBy(() -> EventEnvelopes.of("EV-PRB-01", "001", "[]"));
        assertThat(count("processed_event")).isZero();
    }

    @Test
    @DisplayName("설계 7.9 처리하는 동안 이벤트 번호가 로그에 붙고 끝나면 지워진다")
    void putsEventIdInLogs() {
        AtomicReference<String> eventId = new AtomicReference<>();
        handler.work = probe -> eventId.set(MDC.get(LogContext.EVENT_ID));
        EventEnvelope event = probed("001");

        handler.handle(event);

        assertThat(eventId).hasValue(event.eventId().toString());
        assertThat(MDC.get(LogContext.EVENT_ID)).isNull();
    }

    @Test
    @DisplayName("설계 4.11 트랜잭션 안에서 부르면 거절한다")
    void refusesOuterTransaction() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> handler.handle(probed("001"))));
    }

    @Test
    @DisplayName("규격 10장 처리한 지 30일이 지난 기록만 지운다")
    void deletesOldRecords() {
        handler.handle(probed("001"));
        handler.handle(probed("001"));
        jdbc.sql("""
                UPDATE processed_event SET processed_at = now() - interval '31 days'
                WHERE event_id = (SELECT event_id FROM processed_event LIMIT 1)
                """).update();

        assertThat(expiredRows.delete().applyAsInt(10)).isEqualTo(1);
        assertThat(count("processed_event")).isEqualTo(1);
    }
}
