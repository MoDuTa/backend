package com.moduta.tenant.application.tenant;

import java.util.concurrent.*;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. 조회마다 3초를 제한하고 상대 오류 본문은 기록하지 않는다. */
final class CleanupQueries {
    private CleanupQueries() {}

    static <T> CompletableFuture<T> start(Supplier<T> query) {
        var result = new CompletableFuture<T>();
        Thread worker = Thread.startVirtualThread(() -> {
            try {
                result.complete(query.get());
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        return result.orTimeout(3, TimeUnit.SECONDS).whenComplete((value, error) -> {
            if (error instanceof TimeoutException) worker.interrupt();
        });
    }

    static <T> T read(Supplier<T> query) {
        return start(query).join();
    }

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("정리 확인 자료 누락 또는 불일치");
    }

    static String text(JsonNode data, String field) {
        JsonNode value = data.path(field);
        require(value.isString() && !value.asString().isBlank());
        return value.asString();
    }

    static long number(JsonNode data, String field) {
        JsonNode n = data.path(field);
        require(n.isIntegralNumber() && n.canConvertToLong() && n.asLong() >= 0 && n.asLong() <= 9007199254740991L);
        return n.asLong();
    }

    static boolean yes(JsonNode data, String field) {
        var n = data.path(field);
        return n.isBoolean() && n.asBoolean();
    }
}
