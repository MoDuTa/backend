package com.moduta.tenant.application.tenant;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.domain.tenant.GatewayEvidence;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-12 정리 확인. 최초 승인에는 작업 번호가 없고 재승인에는 기존 작업과 새 증빙을 명시한다. */
@Service
@RequiredArgsConstructor
public class ApproveTeardown {
    private final TenantTransitions transitions;
    private final TeardownChecks checks;
    private final GetRentalHandoverCheck rental;
    private final RefreshRentalHandover refresh;
    private final TransactionTemplate transactions;
    private final BusinessNumbers numbers;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final DatabaseTime clock;

    record Attempt(Optional<String> jobId, boolean existingJob) {
        static final Attempt HELD = new Attempt(Optional.empty(), false);

        static Attempt ineligible(@Nullable String requested) {
            return requested == null ? new Attempt(Optional.empty(), true) : HELD;
        }

        String result() {
            if (jobId.isPresent()) return "APPROVED";
            return existingJob ? "EXISTING_JOB" : "HELD";
        }
    }

    public Optional<String> execute(GatewayEvidence.Observation observed, @Nullable String reapproveJobId) {
        return attempt(observed, reapproveJobId).jobId();
    }

    Attempt attempt(GatewayEvidence.Observation observed, @Nullable String reapproveJobId) {
        var key = observed.key();
        // #375 실행 전 취소·독립 미배포·대체 증빙 합의 전에는 WAITING도 그대로 보류한다.
        if (key.verifyRound() == null) return Attempt.HELD;
        if (!eligible(checks.job(key.tenantId(), false), reapproveJobId)) return Attempt.ineligible(reapproveJobId);
        if (reapproveJobId != null
                && transactions.execute(s -> checks.recordObservation(observed, true))
                        != TeardownChecks.ObservationStatus.MATCHED) return Attempt.HELD;
        var checked = rental.execute(key.tenantId(), key.endAppliedNo())
                .flatMap(c -> refresh.execute(c, RefreshRentalHandover.Purpose.BEFORE_APPROVAL));
        if (checked.isEmpty() || !checked.get().usableAt(clock.now())) return Attempt.HELD;
        return transactions.execute(s -> approve(observed, reapproveJobId, checked.get()));
    }

    private boolean eligible(TeardownChecks.Job job, @Nullable String requested) {
        return requested == null
                ? job.id() == null
                : requested.equals(job.id()) && job.waiting() && job.linked() && job.approved() != null;
    }

    private Attempt approve(
            GatewayEvidence.Observation observed, @Nullable String requested, RentalHandoverCheck refreshed) {
        var key = observed.key();
        String id = key.tenantId();
        var area = transitions.find(id, true).orElse(null);
        if (area == null || !"ENDED".equals(area.status()) || area.applied() != key.endAppliedNo()) return Attempt.HELD;
        var job = checks.job(id, true);
        if (!eligible(job, requested)) return Attempt.ineligible(requested);
        var state = checks.current(id, area.applied(), job, true);
        var latest = state.latest();
        var now = clock.now();
        if (latest == null
                || !latest.matchesObservation(observed)
                || Objects.equals(job.approved(), latest.gatewayCheckId())
                || !refreshed.equals(state.check())
                || !refreshed.freshAt(now)
                || !state.validEvidence(now)
                || !state.prerequisites()
                || latest.completion() == null
                || refreshed.rentalCheckedAt() == null
                || latest.completion().verifiedAt().isAfter(refreshed.rentalCheckedAt())) return Attempt.HELD;

        String jobId = requested == null ? numbers.next() : requested;
        var timestamp = Timestamp.from(now);
        if (requested == null) {
            jdbc.sql("""
                INSERT INTO infrastructure_job(job_id,tenant_id,job_type,status,requested_at)
                VALUES(?,?,'TEARDOWN','WAITING',?)
                """).params(jobId, id, timestamp).update();
            jdbc.sql(
                            "INSERT INTO operation_history(tenant_id,operation_type,actor_role,job_id) VALUES (?,'JOB_REQUEST','SYSTEM',?)")
                    .params(id, jobId)
                    .update();
        }
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,job_id,check_type,target_key,status,evidence_ref,checked_at)
            VALUES(?,?,'FINAL','INFRA','PASS',?,?)
            """)
                .params(
                        id,
                        jobId,
                        key.evidenceId(),
                        Timestamp.from(latest.completion().verifiedAt()))
                .update();
        jdbc.sql("INSERT INTO teardown_approval(job_id,gateway_check_id,approved_at) VALUES(?,?,?)")
                .params(jobId, latest.gatewayCheckId(), timestamp)
                .update();
        if (requested == null)
            outbox.add(OutboxEvent.of(
                            new EventType<>("EV-TNT-06", 1, TenantEvents.Deployment.class),
                            "deployment-requested",
                            id,
                            new TenantEvents.Deployment(id, jobId, "TEARDOWN"))
                    .withTenant(new TenantId(id))
                    .withOccurredAt(now));
        return new Attempt(Optional.of(jobId), false);
    }
}
