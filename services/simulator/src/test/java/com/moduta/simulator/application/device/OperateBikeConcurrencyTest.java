package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.BIKE;
import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.ROOT;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.SESSION_END;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.OperateBikeResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.LockOutcome;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class OperateBikeConcurrencyTest {

    private static final Destination TO_STATION = new Destination(DestinationType.STATION, "001-S1", null, null);

    @Autowired
    OperateBike operateBike;

    @Autowired
    LockArrivedBikes lockArrivedBikes;

    @Autowired
    HandleSessionRequest handleSessionRequest;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void rent() {
        clock.moveTo(START.toZonedDateTime());
        app.createDevice();
        app.devices().changeStation("001-S1", 1, 10, "OPERATING", "001-B017");
        app.rent(RENTAL);
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-03 E1 같은 단말에 잠그기가 동시에 와도 잠금 결과는 한 건이고 순번이 겹치지 않는다")
    void locksOnce() {
        List<Outcome<OperateBikeResult>> outcomes =
                ConcurrentCalls.twice(() -> operate(BikeOperation.MOVE_LOCK, TO_STATION, null));

        assertThat(outcomes)
                .extracting(outcome -> outcome.value().getLockOutcome())
                .containsExactlyInAnyOrder(LockOutcome.LOCKED, LockOutcome.ALREADY_LOCKED);
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
    }

    @RepeatedTest(5)
    @DisplayName("D-SIM-41 도착한 뒤 1분 주기와 잠그기가 겹쳐도 예약한 잠금은 한 번만 한다")
    void locksArrivedOnce() {
        operate(BikeOperation.MOVE_LOCK, TO_STATION, 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> operate(BikeOperation.LOCK, null, null).getLockOutcome(), () -> {
                    lockArrivedBikes.execute();
                    return "done";
                });

        assertThat(outcomes.getFirst().value()).isIn(LockOutcome.LOCKED, LockOutcome.ALREADY_LOCKED);
        assertThat(outcomes.getLast().value()).isEqualTo("done");
        assertThat(app.pendingSeqs()).containsExactly(1L, 2L, 3L);
        assertThat(app.devices().count("lock_result")).isOne();
    }

    @RepeatedTest(5)
    @DisplayName("F-SIM-03 F-SIM-09 A1 잠그기와 세션 종료가 겹쳐도 차례로 처리해 순번이 겹치지 않는다")
    void locksWhileEndingSession() {
        String candidate = app.candidate();

        List<Outcome<Object>> outcomes = ConcurrentCalls.together(
                () -> operate(BikeOperation.MOVE_LOCK, TO_STATION, null).getLockOutcome(),
                () -> handleSessionRequest
                        .execute(AppFixture.command(
                                candidate, SESSION_END, RENTAL, proof(SESSION_KEY, SESSION_END, RENTAL, 1)))
                        .getResult());

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes.getFirst().value()).isEqualTo(LockOutcome.LOCKED);
        // 세션을 먼저 끝냈으면 종료 사건까지 네 건이다
        assertThat(app.pendingSeqs())
                .startsWith(1L, 2L, 3L)
                .hasSizeBetween(3, 4)
                .doesNotHaveDuplicates();
        assertThat(app.devices().count("device_session")).isZero();
    }

    @Test
    @DisplayName("ERD 3.2 도착을 확정하면서 옮길 때도 두 대여소를 단말보다 먼저 번호순으로 잡아, 일괄 놓기와 서로 기다리지 않는다")
    void locksStationsInOrder() throws Exception {
        app.devices().changeStation("001-S2", 1, 10, "OPERATING");
        operate(BikeOperation.MOVE, TO_STATION, 60);
        clock.moveTo(START.plusSeconds(60).toZonedDateTime());

        Future<OperateBikeResult> moving = whileHolding(
                "SELECT 1 FROM station_copy WHERE station_id = '001-S1' FOR UPDATE",
                () -> operate(BikeOperation.MOVE, new Destination(DestinationType.STATION, "001-S2", null, null), null),
                () -> app.devices()
                        .jdbc()
                        .sql("SELECT 1 FROM station_copy WHERE station_id = '001-S2' FOR UPDATE")
                        .query()
                        .listOfRows());

        assertThat(moving.get(10, TimeUnit.SECONDS).getStationId()).isEqualTo("001-S2");
    }

    @Test
    @DisplayName("F-SIM-03 E2 단말을 기다리는 사이 식별번호가 떨어졌으면 거절한다")
    void rejectsBikeUnlinkedWhileWaiting() throws Exception {
        Future<OperateBikeResult> locking = whileHolding(
                "SELECT 1 FROM virtual_device FOR UPDATE",
                () -> operate(BikeOperation.LOCK, null, null),
                () -> app.devices().changeBike(BIKE, 2, null));

        assertThatExceptionOfType(ExecutionException.class)
                .isThrownBy(() -> locking.get(10, TimeUnit.SECONDS))
                .satisfies(e -> assertThat(e.getCause())
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                cause -> assertThat(cause.getErrorCode())
                                        .isEqualTo(SimulatorErrorCode.SIM_DEVICE_NOT_LINKED)));
        assertThat(app.devices().count("lock_result")).isZero();
    }

    /** 한 트랜잭션이 행을 잡은 채 {@code call}이 그 트랜잭션을 기다리게 한 다음, 같은 트랜잭션에서 {@code then}을 하고 커밋한다. */
    private Future<OperateBikeResult> whileHolding(String lockSql, Callable<OperateBikeResult> call, Runnable then) {
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            return Objects.requireNonNull(transaction.execute(status -> {
                JdbcClient jdbc = app.devices().jdbc();
                jdbc.sql(lockSql).query().listOfRows();
                Future<OperateBikeResult> result = other.submit(call);
                long giveUpAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (jdbc.sql(
                                        "SELECT count(*) FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))")
                                .query(Integer.class)
                                .single()
                        == 0) {
                    assertThat(System.nanoTime()).as("기다리는 요청이 없다").isLessThan(giveUpAt);
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                then.run();
                return result;
            }));
        }
    }

    private OperateBikeResult operate(
            BikeOperation operation, @Nullable Destination destination, @Nullable Integer travelSeconds) {
        return operateBike.execute(OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo(BIKE)
                .operation(operation)
                .destination(destination)
                .travelSeconds(travelSeconds)
                .build());
    }
}
