package com.moduta.rental.regional.application.withdrawal;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class CleanWithdrawnUserConcurrencyTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @Autowired
    CleanWithdrawnUser cleanWithdrawnUser;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-27 탈퇴 확정 2단계 시도권을 쓰는 승인과 함께 와도, 승인이 만든 대여 요청에 회원 번호가 남지 않는다")
    void leavesNoUserInConcurrentApproval() {
        fixture.jdbc().sql("""
                        INSERT INTO rent_ticket
                            (rent_request_id, user_id, bike_no, station_id, policy_version, pass_id, ride_minutes,
                             status, issued_at)
                        VALUES (?, ?, ?, ?, 'P1', 'PASS', 60, 'VALID', ?)
                        """).params(RENTAL, USER, BIKE, STATION, START).update();
        CountDownLatch isTicketUsed = new CountDownLatch(1);

        var outcomes = ConcurrentCalls.<Boolean>together(
                () -> transaction.execute(tx -> {
                    // 승인은 시도권을 쓴 뒤 대여 요청을 넣는다(ERD 3.1)
                    fixture.jdbc().sql("UPDATE rent_ticket SET status = 'USED'").update();
                    isTicketUsed.countDown();
                    waitUntilSomeoneIsBlocked();
                    fixture.addRental(RENTAL, BIKE, USER, "ENDED");
                    return true;
                }),
                () -> {
                    isTicketUsed.await();
                    cleanWithdrawnUser.execute(USER, "W1", START);
                    return true;
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(fixture.count("rent_ticket")).isZero();
        assertThat(fixture.row("SELECT * FROM rent_request")).containsEntry("user_id", null);
        assertThat(fixture.row("SELECT * FROM rental")).containsEntry("user_id", null);
    }

    /** 다른 연결이 이 트랜잭션의 잠금을 기다릴 때까지 기다린다. */
    private void waitUntilSomeoneIsBlocked() {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(5))
                .until(() -> fixture.count("pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))") > 0);
    }
}
