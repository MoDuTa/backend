package com.moduta.account.application.manualcheck;

import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** F-ACC-25·26 담당자의 재확인 실행. 재배정 뒤에도 처음 수행자와 입력으로 기록한다. */
public record ManualRecheck(StaffActor actor, String id, IdempotencyKey key, String reason) {
    public record Result(
            String result,
            String manualCheckId,
            String manualCheckStatus,
            String kind,
            String originRequestId,
            String originStatus,
            @Nullable String rejectCode,
            int recheckCount,
            OffsetDateTime checkedAt) {}

    public IdempotentResponse save(IdempotentExecutor idem, Supplier<IdempotentResponse> action) {
        return idem.execute("API-ACC-75", key, reason, action);
    }

    public IdempotentResponse response(
            ManualCheckAudit audit,
            String owner,
            @Nullable String tenant,
            String origin,
            String outcome,
            @Nullable String rejectCode,
            int count,
            Instant now) {
        String auditResult = switch (outcome) {
            case "CONFIRMED" -> "SUCCESS";
            case "RESTORED" -> "REJECTED";
            case "UNKNOWN" -> "HELD";
            default -> throw new IllegalArgumentException("재확인 결과 오류");
        };
        audit.record(actor, "MANUAL_CHECK_RECHECKED", id, owner, tenant, auditResult, reason.strip(), now);
        boolean decided = !"UNKNOWN".equals(outcome);
        var result = new Result(
                outcome,
                id,
                decided ? "CLOSED" : "OPEN",
                tenant == null ? "WITHDRAWAL_UNRESOLVED" : "DRIVER_STOP_UNRESOLVED",
                origin,
                decided ? outcome : "PENDING",
                rejectCode,
                count,
                now.atOffset(ZoneOffset.ofHours(9)));
        return new IdempotentResponse(200, result, decided);
    }

    @Override
    public String toString() {
        return "ManualRecheck[redacted]";
    }
}
