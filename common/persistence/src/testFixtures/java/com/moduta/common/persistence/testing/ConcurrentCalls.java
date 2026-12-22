package com.moduta.common.persistence.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

/** pod 두 개가 같은 일을 함께 하는 상황을 스레드 두 개로 흉내 낸다. 스레드마다 자기 트랜잭션을 쓴다. */
public final class ConcurrentCalls {

    private ConcurrentCalls() {}

    /**
     * 한쪽의 결과.
     *
     * @param value 돌려준 값
     * @param error 던진 예외. 성공했으면 null
     */
    public record Outcome<T>(@Nullable T value, @Nullable Throwable error) {}

    /** 같은 호출을 두 스레드에서 같은 순간에 시작한다. */
    public static <T> List<Outcome<T>> twice(Callable<T> call) {
        return together(call, call);
    }

    /** 두 호출을 같은 순간에 시작하고, 넘긴 순서대로 결과를 돌려준다. */
    public static <T> List<Outcome<T>> together(Callable<T> first, Callable<T> second) {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : List.of(first, second)) {
                futures.add(threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<Outcome<T>> outcomes = new ArrayList<>();
            for (Future<T> future : futures) {
                outcomes.add(outcome(future));
            }
            return outcomes;
        } finally {
            threads.shutdownNow();
        }
    }

    private static <T> Outcome<T> outcome(Future<T> future) {
        try {
            return new Outcome<>(future.get(30, TimeUnit.SECONDS), null);
        } catch (ExecutionException e) {
            return new Outcome<>(null, e.getCause());
        } catch (TimeoutException e) {
            throw new AssertionError("30초 안에 끝나지 않았습니다. 서로 잠금을 기다리는지 확인하세요", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
