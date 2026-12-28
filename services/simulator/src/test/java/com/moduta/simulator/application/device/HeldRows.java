package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 다른 트랜잭션이 잡은 행을 기다리는 요청을 만든다. */
record HeldRows(JdbcClient jdbc, TransactionTemplate transaction) {

    /** 한 트랜잭션이 행을 잡은 채 {@code call}이 그 트랜잭션을 기다리게 한 다음, 같은 트랜잭션에서 {@code then}을 하고 커밋한다. */
    <T> Future<T> whileHolding(String lockSql, Callable<T> call, Runnable then) {
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            return Objects.requireNonNull(transaction.execute(status -> {
                hold(lockSql);
                Future<T> result = other.submit(call);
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

    /** 지금 트랜잭션에서 행을 잡는다. */
    void hold(String lockSql) {
        jdbc.sql(lockSql).query().listOfRows();
    }
}
