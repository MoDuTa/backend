package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.tenant.CleanupLog.Reason;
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
        return await(start(query));
    }

    static <T> T await(CompletableFuture<T> query) {
        T value = query.join();
        if (value == null) throw new Rejected(Reason.NO_RESPONSE);
        return value;
    }

    static final class Rejected extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        final Reason reason;

        Rejected(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }
    }

    static void require(boolean valid) {
        if (!valid) throw new Rejected(Reason.MISMATCH);
    }

    static void required(boolean valid) {
        if (!valid) throw new Rejected(Reason.INVALID_RESPONSE);
    }

    static String text(JsonNode data, String field) {
        JsonNode value = data.path(field);
        required(value.isString() && !value.asString().isBlank());
        return value.asString();
    }

    static long number(JsonNode data, String field) {
        JsonNode n = data.path(field);
        required(n.isIntegralNumber() && n.canConvertToLong() && n.asLong() >= 0 && n.asLong() <= 9007199254740991L);
        return n.asLong();
    }

    static boolean yes(JsonNode data, String field) {
        var n = data.path(field);
        required(n.isBoolean());
        return n.asBoolean();
    }
}
