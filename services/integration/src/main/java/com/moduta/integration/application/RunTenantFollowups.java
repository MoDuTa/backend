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
    private final com.moduta.integration.domain.AssetReconciliationRepository reconciliation;
    private final ApplyAssets applyAssets;
    private final EndPendingMembers pending;

    public void execute() {
        tx.executeWithoutResult(s -> {
            queue.transfer();
            queue.requeueImplemented();
        });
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
            var due = new java.util.ArrayList<String>();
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
                queue.finish(claim, perform(claim, state, due));
            });
            // 대기 저장을 커밋한 뒤에만 외부 조회·전송. 결과 확정 여부는 다음 대조에서 확인한다.
            for (String id : due) {
                try {
                    applyAssets.fillMissing(id, claim.applied());
                } catch (RuntimeException failure) {
                    log.warn(
                            "자산 보충 재확인 제출 번호={} 원인 유형={}",
                            id,
                            failure.getClass().getSimpleName());
                }
            }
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

    private Outcome perform(Claim claim, State state, java.util.List<String> due) {
        if (state.applied < claim.applied()) return WAIT_CONDITION;
        if ("ENDED".equals(state.status)) {
            if (claim.applied() != state.applied) return SUPERSEDED;
            return switch (claim.step()) {
                // 접수는 같은 사본을 잠그고 검사한다. 종료 사본이 확정되어야 차단이 성립한다.
                case "STOP_REGISTRATION" -> state.allowed ? WAIT_CONDITION : DONE;
                case "CHECK_SENT_ASSETS" -> checkSentAssets();
                case "PURGE_MEMBER_BODIES" -> closePending(state.applied);
                default -> UNSUPPORTED;
            };
        }
        if (state.ending) return WAIT_CONDITION;
        return switch (claim.step()) {
            case "CHECK_ASSETS", "FILL_MISSING" -> {
                if (claim.applied() != state.applied) yield SUPERSEDED;
                boolean active = "FILL_MISSING".equals(claim.step());
                if (!state.allowed || !(active ? "ACTIVE" : "READY").equals(state.status)) yield WAIT_CONDITION;
                refusals.recordRecovery(state.change);
                if (reconciliation.complete(permission.region())) yield DONE;
                if (active) due.addAll(reconciliation.due(permission.region()));
                yield WAIT_CONDITION;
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

    /** D-ITG-55. 회원번호 없는 가입 대기·불일치 보류는 안내 대상이 아니다. */
    private Outcome closePending(long applied) {
        int connected = pending.closeConnected(applied);
        if (connected < 0) return WAIT_CONDITION;
        var origins = db.sql("""
 select o.origin_id from member_origin o
 where o.user_id is null and o.terminated_at is null
 and exists(select from transfer_request q where q.origin_id=o.origin_id and q.purpose='ACCOUNT'
 and q.status='STORED' and q.account_result='WAITING')
 and not exists(select from transfer_request q where q.origin_id=o.origin_id
 and (q.purpose<>'ACCOUNT' or (q.status not in ('REJECTED','ENDED') and (q.status<>'STORED' or q.account_result is distinct from 'WAITING'))))
 and exists(select from migration_member m join migration b using(migration_id) where b.is_current and b.status='VERIFIED' and b.revoked_at is null and m.origin_id=o.origin_id and
 ((o.is_first_login_pending and m.status in ('KEEPING','WAITING')) or (o.is_first_login_pending is not false and m.status='HELD' and m.hold_reason in ('ITG_NAME_MISMATCH','ITG_BIRTH_DATE_MISMATCH','ITG_PASS_REQUIRED'))))
 order by o.origin_id for update of o
 """).query(String.class).list();
        for (String origin : origins) EndMemberRecords.end(db, origin, "TENANT_ENDED");
        // 종전 계정 안내, 미확정 요청 인계 등 나머지 처리의 완료를 대신 확정하지 않는다.
        if ((origins.isEmpty() && connected == 0)
                || db.sql(
                                "select exists(select from migration_member where status not in ('ENDED','COMPLETED')) or exists(select from temporary_record)")
                        .query(Boolean.class)
                        .single()) return UNSUPPORTED;
        return DONE;
    }

    private Outcome checkSentAssets() {
        return hasPendingAssets(db) ? WAIT_CONDITION : DONE;
    }

    private static boolean hasPendingAssets(org.springframework.jdbc.core.simple.JdbcClient db) {
        return db.sql("""
select exists(select from exception_case where error_class='ITG_ASSET_RESULT_CONFLICT' and target_kind='SUBMISSION' and resolved_at is null)
or exists(select from asset_row r join asset_batch b using(stage_id,batch_id)
 where b.sent_at is not null and r.status in ('PENDING','UNKNOWN'))
or exists(select from asset_resume x join asset_resume_row d using(stage_id,resume_id)
 where x.requested_at is not null and x.rejected_at is null and d.confirmed_at is null)
""").query(Boolean.class).single();
    }
}
