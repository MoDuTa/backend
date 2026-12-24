package com.moduta.simulator.application.pg;

import static com.moduta.simulator.application.pg.PgCommands.cancel;
import static com.moduta.simulator.application.pg.PgTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.pg.PgTestConfig.PgFixture;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.domain.pg.MockCard;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** 늦은 승인의 판정이 pod의 시계가 아니라 DB 시각을 따르는지 본다. 두 시각을 따로 옮긴다(디렉터리 설계 4.7). */
@IntegrationTest
@SpringBootTest
@Import(PgTestConfig.class)
class LateApprovalDatabaseTimeTest {

    private static final OffsetDateTime VISIBLE_AT = START.plusMinutes(5);
    private static final OffsetDateTime JUST_BEFORE = VISIBLE_AT.minusNanos(1000);

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        SettableDatabaseTime databaseTime() {
            return new SettableDatabaseTime();
        }
    }

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    GetMockPayment getMockPayment;

    @Autowired
    PgFixture fixture;

    @Autowired
    MovableClock podClock;

    @Autowired
    SettableDatabaseTime databaseTime;

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("F-SIM-13 D-SIM-21 pod의 시계가 빠르거나 늦어도 늦은 승인은 DB 시각으로 5분부터 보인다")
    void showsLateApprovalByDatabaseTime(Duration podSkew) {
        moveTo(START, podSkew);
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);

        moveTo(JUST_BEFORE, podSkew);
        assertThat(find("P1").getResult()).isEqualTo("NOT_FOUND");

        moveTo(VISIBLE_AT, podSkew);
        assertThat(find("P1").getResult()).isEqualTo("APPROVED");
        assertThat(find("P1").getRequestedAt()).isEqualTo(START);
    }

    @ParameterizedTest
    @CsvSource({"PT10M, PT-10M", "PT-10M, PT10M"})
    @DisplayName("F-SIM-12 한 pod가 승인으로 답한 늦은 승인은 시계가 다른 pod에서도 취소된다")
    void cancelsOnceShown(Duration skewOfQueryingPod, Duration skewOfCancelingPod) {
        moveTo(START, Duration.ZERO);
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);
        moveTo(VISIBLE_AT, skewOfQueryingPod);
        assertThat(find("P1").getResult()).isEqualTo("APPROVED");

        moveTo(VISIBLE_AT, skewOfCancelingPod);
        CancelPaymentResult canceled =
                cancelPayment.execute(cancel("R1", "P1", 400)).orElseThrow();

        assertThat(canceled.getResult()).isEqualTo("CANCELED");
        assertThat(canceled.getCanceledTotal()).isEqualTo(400);
        assertThat(canceled.getProcessedAt()).isEqualTo(VISIBLE_AT);
        assertThat(fixture.cancel("R1")).containsEntry("result", "CANCELED");
    }

    @Test
    @DisplayName("F-SIM-12 D-SIM-34 5분이 되기 직전에 온 취소가 같은 환불 번호의 취소와 겹치면 시각을 다시 읽어 누계까지 답한다")
    void readsTimeAgainForRetry() {
        moveTo(START, Duration.ZERO);
        fixture.pay("P1", 1000, MockCard.LATE_APPROVE);
        moveTo(JUST_BEFORE, Duration.ZERO);
        // 이 요청이 시각을 읽은 바로 뒤에 5분이 되고, 다른 pod가 같은 환불 번호를 먼저 취소한다
        databaseTime.afterNextRead(() -> {
            moveTo(VISIBLE_AT, Duration.ZERO);
            CompletableFuture.runAsync(() -> cancelPayment.execute(cancel("R1", "P1", 400)))
                    .join();
        });

        CancelPaymentResult answer =
                cancelPayment.execute(cancel("R1", "P1", 400)).orElseThrow();

        assertThat(answer.getResult()).isEqualTo("CANCELED");
        assertThat(answer.getCanceledTotal()).isEqualTo(400);
        assertThat(answer.getProcessedAt()).isEqualTo(VISIBLE_AT);
        assertThat(fixture.canceledTotal("P1")).isEqualTo(400);
        assertThat(fixture.count("mock_cancel")).isOne();
    }

    private GetMockPaymentResult find(String paymentId) {
        return getMockPayment.execute(paymentId).orElseThrow();
    }

    private void moveTo(OffsetDateTime time, Duration podSkew) {
        databaseTime.now = time.toInstant();
        podClock.moveTo(time.plus(podSkew).toZonedDateTime());
    }

    static final class SettableDatabaseTime implements DatabaseTime {

        private final AtomicReference<@Nullable Runnable> afterNextRead = new AtomicReference<>();
        private volatile Instant now = START.toInstant();

        /** 다음에 시각을 읽은 쪽이 그 값을 쓰기 전에 한 번 실행한다. */
        void afterNextRead(Runnable action) {
            afterNextRead.set(action);
        }

        @Override
        public Instant now() {
            Instant read = now;
            Runnable action = afterNextRead.getAndSet(null);
            if (action != null) {
                action.run();
            }
            return read;
        }
    }
}
