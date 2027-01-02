package com.moduta.rental.regional.application.anomaly;

import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ADMIN;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.ANOMALY;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.USER;
import static com.moduta.rental.regional.application.anomaly.ExceptionFixture.time;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.anomaly.dto.ConfirmPendingFeeCommand;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.domain.rental.FirstFee;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class ConfirmPendingFeeConcurrencyTest {

    @Autowired
    ConfirmPendingFee confirmPendingFee;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcClient jdbc;

    ExceptionFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new ExceptionFixture(jdbc);
        fixture.addPolicy("P1", "2026-12-01T00:00:00");
        fixture.addPolicy("P2", "2026-12-01T00:00:00");
        jdbc.sql("UPDATE policy_copy SET unit_fee = 5000 WHERE policy_version = 'P2'")
                .update();
        fixture.addPendingRental(USER, "2026-12-19T15:20:28");
    }

    @RepeatedTest(10)
    @DisplayName("F-RNT-15, D-RNT-141 두 관리자가 서로 다른 버전으로 함께 확정해도 요금과 EV-RNT-02는 하나이고 두 답이 같다")
    void confirmsOnce() {
        var outcomes = ConcurrentCalls.together(() -> confirm("P1"), () -> confirm("P2"));

        assertThat(outcomes).extracting(ConcurrentCalls.Outcome::error).containsOnlyNulls();
        FirstFee first = Objects.requireNonNull(outcomes.getFirst().value());
        FirstFee second = Objects.requireNonNull(outcomes.getLast().value());
        assertThat(first.policyVersion()).isEqualTo(second.policyVersion());
        assertThat(first.amount()).isEqualTo(second.amount());
        assertThat(first.confirmedAt()).isAtSameInstantAs(second.confirmedAt());
        assertThat(fixture.count("rental_fee WHERE revision = 1")).isEqualTo(1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-RNT-02")).hasSize(1);
    }

    @Test
    @DisplayName("F-RNT-15, F-RNT-03 A4-2 늦게 온 잠금 기록이 종료 시각을 바꾸는 중이면 기다렸다가 바뀐 시각으로 계산한다")
    void usesChangedEndTime() {
        CountDownLatch isChanged = new CountDownLatch(1);

        var outcomes = ConcurrentCalls.<Integer>together(
                () -> transaction.execute(tx -> {
                    jdbc.sql("UPDATE rental SET ended_at = ?")
                            .param(time("2026-12-19T15:45:00"))
                            .update();
                    isChanged.countDown();
                    waitUntilSomeoneIsBlocked();
                    return 0;
                }),
                () -> {
                    isChanged.await();
                    return confirm("P1").amount();
                });

        assertThat(outcomes).extracting(ConcurrentCalls.Outcome::error).containsOnlyNulls();
        assertThat(outcomes.getLast().value()).isEqualTo(2000);
        assertThat(fixture.row("SELECT amount, ended_at = (SELECT ended_at FROM rental) AS is_same FROM rental_fee"))
                .containsEntry("amount", 2000)
                .containsEntry("is_same", true);
        assertThat(OutboxEvents.ofType(jdbc, "EV-RNT-02")
                        .getFirst()
                        .payload()
                        .path("endedAt")
                        .asString())
                .isEqualTo("2026-12-19T15:45:00+09:00");
    }

    private FirstFee confirm(String policyVersion) {
        return confirmPendingFee.execute(ConfirmPendingFeeCommand.builder()
                .anomalyId(ANOMALY)
                .adminId(ADMIN)
                .isCentralMaster(false)
                .policyVersion(policyVersion)
                .build());
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }
}
