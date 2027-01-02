package com.moduta.tenant.application.tenant;

import com.moduta.tenant.application.port.CleanupPort.End;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.Level;

/** F-TNT-12 정리 확인. 종료 건 한 번의 실행에서 같은 업무·사유는 한 번만 남긴다. */
@Slf4j
final class CleanupLog {
    enum Task {
        CLEANUP,
        RENTAL,
        FIELD_OPS,
        REPORT,
        EVIDENCE,
        MILEAGE_CUTOFF,
        STATISTICS_CUTOFF,
        HANDOVER,
        PRESERVE,
        INTEGRATION,
        ACCOUNT,
        ACCOUNT_PROOF,
        MIGRATION_LIST
    }

    enum Reason {
        REMAINING,
        END_NOT_REFLECTED,
        APPLIED_NO_BEHIND,
        NO_RESPONSE,
        CALL_FAILED,
        INVALID_RESPONSE,
        MISMATCH,
        INTERNAL_ERROR
    }

    private record Entry(Enum<?> task, Reason reason) {}

    private final String tenantId;
    private final Set<Entry> recorded = new HashSet<>();
    private @Nullable Long endAppliedNo;

    CleanupLog(String tenantId) {
        this.tenantId = tenantId.matches("[0-9]{3}") ? tenantId : "UNKNOWN";
    }

    void identify(End end) {
        endAppliedNo = end.endAppliedNo();
    }

    // 호출을 기다리는 쪽에서만 기록한다. 이관 결과 업무는 Operation 상수를 그대로 쓴다.
    void report(Enum<?> task, Reason reason) {
        if (!recorded.add(new Entry(task, reason))) return;
        Level level = switch (reason) {
            case REMAINING, END_NOT_REFLECTED, APPLIED_NO_BEHIND -> Level.INFO;
            default -> Level.WARN;
        };
        log.atLevel(level)
                .log(
                        "F-TNT-12 tenantId={} endAppliedNo={} task={} reason={}",
                        tenantId,
                        endAppliedNo == null ? "UNKNOWN" : endAppliedNo,
                        task.name(),
                        reason);
    }

    <T> @Nullable T attempt(Enum<?> task, Supplier<T> call) {
        try {
            return call.get();
        } catch (CompletionException failure) {
            report(task, failure.getCause() instanceof TimeoutException ? Reason.NO_RESPONSE : Reason.CALL_FAILED);
        } catch (CleanupQueries.Rejected rejected) {
            report(task, rejected.reason);
        } catch (DateTimeParseException | NumberFormatException invalid) {
            report(task, Reason.INVALID_RESPONSE);
        } catch (RuntimeException internal) {
            report(task, Reason.INTERNAL_ERROR);
        }
        return null;
    }
}
