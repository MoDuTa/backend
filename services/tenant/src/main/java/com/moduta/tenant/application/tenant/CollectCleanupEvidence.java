package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.CleanupEvidenceHistory.*;
import static com.moduta.tenant.application.tenant.CleanupQueries.*;
import static com.moduta.tenant.application.tenant.MigrationEvidence.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.port.CleanupPort;
import com.moduta.tenant.application.port.CleanupPort.End;
import com.moduta.tenant.application.port.CleanupPort.Proof;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 완료일은 고정하고 대상별 최신 시도만 승인 근거가 되게 한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class CollectCleanupEvidence {
    private final Optional<CleanupPort> provider;
    private final CleanupEvidenceHistory history;
    private final TransactionTemplate transaction;
    private final DatabaseTime clock;
    private final JsonMapper json;

    /** 전환 전 지정 실행은 전량을 재검증한다. 전환 뒤에는 미완료 마감 대조만 재개한다. */
    public void execute(@Nullable String tenantId) {
        if (provider.isEmpty()) return;
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("증빙 조회는 트랜잭션 밖에서 시작해야 합니다");
        for (String id : tenantId == null ? history.waiting() : List.of(tenantId)) {
            try {
                var attempt = transaction.execute(s -> history.begin(id));
                attempt.ifPresent(a -> verify(provider.get(), a, tenantId != null));
            } catch (RuntimeException unavailable) {
                log.warn("F-TNT-12 지자체 {} 증빙 수집 보류, 다음 회차에 재확인", id);
            }
        }
    }

    private void verify(CleanupPort port, Attempt a, boolean force) {
        var end = a.area().end();
        String tenant = end.tenantId();
        var mileage = attempt(() -> cutoff(a.area(), read(() -> port.mileage(tenant)), false));
        var statistics = attempt(() -> cutoff(a.area(), read(() -> port.statistics(tenant)), true));
        boolean active = transaction.execute(s -> {
            if (!history.current(a)) return false;
            history.finish(
                    a, a.mileage(), mileage, mileage == null ? null : a.area().deadline());
            history.finish(
                    a,
                    a.statistics(),
                    statistics,
                    statistics == null ? null : a.area().deadline());
            return a.preservation().isPresent();
        });
        if (!active) return;
        // 보존 확인을 끝까지 대기 상태로 두어 동일성 대조 중에는 승인할 수 없게 한다.
        var handover = attempt(() -> manual(end, read(() -> port.handover(end))));
        var preserve = attempt(() -> manual(end, read(() -> port.preservation(end))));
        try {
            var data = MigrationEvidence.load(port, end);
            var plan = transaction.execute(s -> history.prepare(a, data, force, handover));
            if (plan.isEmpty()) return;
            Batch batch = plan.get();
            Map<Target, String> results = new HashMap<>();
            batch.readbacks().forEach((target, id) -> {
                var result = attempt(() -> json.writeValueAsString(MigrationEvidence.query(
                        port,
                        clock,
                        end,
                        target,
                        Objects.requireNonNull(data.lists().get(target)))));
                if (result != null) results.put(target, result);
            });
            // 조회 중 범위·명단이 바뀌면 섞인 자료를 확정하지 않는다.
            var latest = attempt(() -> MigrationEvidence.load(port, end));
            transaction.executeWithoutResult(s -> {
                if (!history.current(a, batch)) return;
                history.finish(a, a.preservation().orElseThrow(), preserve, null);
                if (batch.unchanged() && data.equals(latest)) return;
                var accounts = batch.unchanged() ? history.accounts(end, data) : batch.accounts();
                accounts.forEach((scope, id) -> {
                    if (latest != null
                            && Objects.equals(
                                    data.accounts().get(scope),
                                    latest.accounts().get(scope)))
                        history.recordAccount(
                                a,
                                id,
                                scope,
                                Objects.requireNonNull(data.accounts().get(scope)));
                    else history.finish(a, id, null, null);
                });
                batch.readbacks()
                        .forEach((target, id) -> history.finish(
                                a,
                                id,
                                latest != null
                                                && Objects.equals(
                                                        data.lists().get(target),
                                                        latest.lists().get(target))
                                        ? results.get(target)
                                        : null,
                                null));
                if (latest != null && !data.equals(latest)) history.changed(a, accounts, data, latest);
                history.handover(a, handover, data.equals(latest) ? history.scopes(a, data) : null);
            });
        } catch (RuntimeException invalid) {
            transaction.executeWithoutResult(s -> {
                if (!history.current(a)) return;
                history.finish(a, a.preservation().orElseThrow(), preserve, null);
                history.handover(a, handover, null);
            });
            log.warn("F-TNT-12 지자체 {} 인수·이관 대조 보류", tenant);
        }
    }

    private static <T> @Nullable T attempt(Supplier<T> call) {
        try {
            return call.get();
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private String manual(End end, Proof proof) {
        require(end.equals(proof.end()) && proof.verified() && proof.reference().matches("[A-Za-z0-9._-]{1,100}"));
        return json.writeValueAsString(List.of(end.endAppliedNo(), proof.reference()));
    }

    private String cutoff(Area area, JsonNode data, boolean statistics) {
        require(text(data, "tenantId").equals(area.end().tenantId()));
        JsonNode row = data;
        if (statistics) {
            var sources = data.path("sources");
            require(yes(data, "isAllCompleted") && sources.isArray() && sources.size() == 1);
            row = sources.path(0);
            require("RENTAL".equals(text(row, "sourceService")));
        } else require(yes(data, "isCompleted") && number(row, "noResponseDays") == 0);
        require("COMPLETED".equals(text(row, "scopeStatus"))
                && number(row, "pendingCount") == 0
                && area.deadline().equals(LocalDate.parse(text(row, "closingDate")))
                && !LocalDate.parse(text(row, "lastDoneDate")).isBefore(area.deadline()));
        var closed = OffsetDateTime.parse(text(row, "closedAt")).toInstant();
        require(!closed.isBefore(area.cleaned()) && !closed.isAfter(clock.now()));
        return json.writeValueAsString(List.of(
                area.end().endAppliedNo(),
                statistics ? "API-STT-03" : "API-MIL-15",
                text(row, "lastDoneDate"),
                0,
                closed.toString()));
    }
}
