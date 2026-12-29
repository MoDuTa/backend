package com.moduta.integration.application;

import static com.moduta.integration.application.TenantRecoveryQueue.Outcome.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.integration.application.TenantRecoveryQueue.Claim;
import com.moduta.integration.application.TenantRecoveryQueue.Outcome;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ITG-05·15. 선점 커밋 후 원본을 조회하고, 지역 안의 업무는 결과 확정과 함께 저장한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunTenantFollowups {
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final TenantRecoveryQueue queue;
    private final AssetPermission permission;
    private final AssetRefusals refusals;

    public void execute() {
        tx.executeWithoutResult(s -> queue.transfer());
        drain(false);
    }

    public void retryDue() {
        drain(true);
    }

    private void drain(boolean retriesOnly) {
        for (int i = 0; i < 100; i++) {
            var next = Objects.requireNonNull(tx.execute(s -> queue.claim(retriesOnly)));
            if (next.isEmpty()) return;
            run(next.get());
        }
    }

    private void run(Claim claim) {
        try {
            // 운영 종료는 같은 지자체 번호에서 되돌릴 수 없다. 종료 후에는 원본 장애로 차단을 늦추지 않는다.
            boolean ended = db.sql("select exists(select from tenant_state where singleton_id=1 and status='ENDED')")
                    .query(Boolean.class)
                    .single();
            var source = ended ? null : permission.fetch();
            tx.executeWithoutResult(s -> {
                if (!queue.owns(claim)) return;
                if (source != null) {
                    String reason = refusals.reason(source);
                    if (reason != null && !"DENIED".equals(reason)) throw new IllegalStateException("지자체 판정 불가");
                    long change = permission.apply(source);
                    if (change < 0
                            && !"ENDED".equals(source.path("operationStatus").asString("")))
                        throw new IllegalStateException("지자체 상태 재확인 필요");
                }
                var state = stateForUpdate();
                queue.finish(claim, perform(claim, state));
            });
        } catch (RuntimeException failure) {
            log.warn(
                    "지자체 후속 처리 재확인 task={} claim={} error={}",
                    claim.id(),
                    claim.generation(),
                    failure.getClass().getSimpleName());
            // F-ITG-15 5단계는 연속 무응답만 센다. HTTP 5xx는 응답을 받았으므로 재시도만 한다.
            boolean noResponse = failure instanceof org.springframework.web.client.ResourceAccessException
                    || (failure instanceof RemoteCallException remote && remote.isNoResponse());
            var outcome = noResponse ? NO_RESPONSE : RETRY;
            tx.executeWithoutResult(s -> {
                if (queue.owns(claim)) queue.finish(claim, outcome);
            });
        }
    }

    private record State(String status, long applied, long change, boolean allowed, boolean ending, String scope) {}

    private State stateForUpdate() {
        return db.sql("""
                select status,applied_no,change_no,decision_flags->>'isAssetRegistrationAllowed'='true',
                scheduled_status='ENDED' and scheduled_at<=clock_timestamp(),migration_scope
                from tenant_state where singleton_id=1 for update
                """)
                .query((r, i) -> new State(
                        r.getString(1), r.getLong(2), r.getLong(3), r.getBoolean(4), r.getBoolean(5), r.getString(6)))
                .single();
    }

    private Outcome perform(Claim claim, State state) {
        if (state.applied < claim.applied()) return WAIT_CONDITION;
        if ("ENDED".equals(state.status)) {
            if (claim.applied() != state.applied) return SUPERSEDED;
            return switch (claim.step()) {
                // 접수는 같은 사본을 잠그고 검사한다. 종료 사본이 확정되어야 차단이 성립한다.
                case "STOP_REGISTRATION" -> state.allowed ? WAIT_CONDITION : DONE;
                case "CHECK_SENT_ASSETS" -> checkSentAssets();
                default -> UNSUPPORTED;
            };
        }
        if (state.ending) return WAIT_CONDITION;
        return switch (claim.step()) {
            case "CHECK_ASSETS", "FILL_MISSING" -> {
                if (!state.allowed) yield WAIT_CONDITION;
                // 거절된 자산의 허용 복구만 기록한다. 실제 목록 대조·보충은 별도 업무다.
                refusals.recordRecovery(state.change);
                yield UNSUPPORTED;
            }
            case "PREPARE_POLICY", "PREPARE_MEMBERS", "RESUME_ACCOUNTS", "TRANSFER_RIGHTS" -> {
                if (!"REQUIRED".equals(state.scope) || "PAUSED".equals(state.status)) yield WAIT_CONDITION;
                yield UNSUPPORTED;
            }
            case "PAUSE_POLICY", "PAUSE_MEMBERS" ->
                "PAUSED".equals(state.status) && state.applied == claim.applied() ? UNSUPPORTED : SUPERSEDED;
            default -> UNSUPPORTED;
        };
    }

    private Outcome checkSentAssets() {
        // 등록 이력이 있으면 F-ITG-14의 실제 결과 조회 전까지 완료할 수 없다.
        boolean pending = db.sql("""
                select exists(select from asset_submission where job_id is not null)
                or exists(select from asset_batch)
                or exists(select from asset_resume)
                """).query(Boolean.class).single();
        return pending ? UNSUPPORTED : DONE;
    }
}
