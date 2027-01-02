package com.moduta.tenant.application.tenant;

import com.moduta.tenant.domain.tenant.GatewayEvidence;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-TNT-12 정리 확인. 승인 명령과 삭제 직전 조회가 같은 근거를 대조한다. */
@Component
@RequiredArgsConstructor
class TeardownChecks {
    private final JdbcClient jdbc;
    private final TenantTransitions transitions;
    private final com.moduta.common.persistence.DatabaseTime clock;
    private final GetGatewayEvidence evidence;
    private final GetRentalHandoverCheck rental;

    record Job(
            @Nullable String id,
            boolean waiting,
            boolean linked,
            @Nullable Long approved,
            boolean invalidated,
            boolean confirmed) {}

    record State(
            long end,
            Job job,
            boolean missing,
            @Nullable GatewayEvidence latest,
            @Nullable RentalHandoverCheck check,
            boolean observed,
            boolean prerequisites) {
        boolean validEvidence(Instant now) {
            if (latest == null
                    || !observed
                    || latest.invalidation() != null
                    || latest.completion() == null
                    || latest.key().verifyRound() == null
                    || check == null
                    || check.rentalCheckedAt() == null
                    || check.rentalCheckedAt().isAfter(now)
                    || latest.completion().verifiedAt().isAfter(now)) return false;
            return GetGatewayEvidence.matchesVerification(latest.key(), latest.completion(), check);
        }

        @Nullable
        String denial(Instant now) {
            boolean valid = validEvidence(now);
            boolean approved = latest != null && Objects.equals(job.approved(), latest.gatewayCheckId());
            if (valid && !approved && job.approved() != null && check != null && check.freshAt(now))
                return "REAPPROVAL_REQUIRED";
            if (job.invalidated()) return "EVIDENCE_INVALIDATED";
            if (missing) return "EVIDENCE_MISSING";
            if (!valid || !approved || !job.confirmed() || !prerequisites || check == null)
                return "TEARDOWN_CONDITIONS_NOT_MET";
            return check.freshAt(now) ? null : "RENTAL_CHECK_STALE";
        }
    }

    Job job(String tenant, boolean lock) {
        // 1개뿐인 철거 작업에서 가장 큰 승인 순번을 먼저 고른다. 무효화된 승인도 제외하지 않는다.
        return jdbc.sql("""
            SELECT j.job_id,j.status,a.gateway_check_id,a.invalidated_at,
              EXISTS (SELECT FROM decommission_check_history d WHERE d.tenant_id=j.tenant_id
                AND d.job_id=j.job_id AND d.check_type='FINAL') linked,
              (f.status='PASS' AND f.job_id=j.job_id AND f.evidence_ref=a.evidence_id) confirmed
            FROM infrastructure_job j
            LEFT JOIN LATERAL (
              SELECT x.gateway_check_id,e.evidence_id,e.invalidated_at
              FROM teardown_approval x JOIN gateway_evidence e USING(gateway_check_id)
              WHERE x.job_id=j.job_id ORDER BY x.approval_id DESC LIMIT 1
            ) a ON true
            LEFT JOIN LATERAL (
              SELECT status,job_id,evidence_ref FROM decommission_check_history WHERE tenant_id=j.tenant_id
                AND check_type='FINAL' AND target_key='INFRA' ORDER BY check_id DESC LIMIT 1
            ) f ON true
            WHERE j.tenant_id=? AND j.job_type='TEARDOWN'
            """ + (lock ? " FOR UPDATE OF j" : ""))
                .param(tenant)
                .query((r, n) -> new Job(
                        r.getString("job_id"),
                        "WAITING".equals(r.getString("status")),
                        r.getBoolean("linked"),
                        r.getObject("gateway_check_id", Long.class),
                        r.getTimestamp("invalidated_at") != null,
                        r.getBoolean("confirmed")))
                .optional()
                .orElse(new Job(null, false, false, null, false, false));
    }

    private record Candidate(String id, @Nullable Instant verifiedAt, boolean observed) {}

    State current(String tenant, long end, Job job, boolean lock) {
        // 무효화한 최신 완료를 건너뛰어 이전 증빙을 되살리지 않는다. 같은 시각은 순서를 알 수 없다.
        var rows = jdbc.sql("""
            SELECT e.evidence_id,e.verified_at,
              (c.status='PASS' AND c.evidence_ref=e.observation_id AND c.checked_at>=e.verified_at) observed
            FROM status_history h JOIN gateway_evidence e USING(history_id)
            LEFT JOIN LATERAL (
              SELECT status,evidence_ref,checked_at FROM decommission_check_history
              WHERE tenant_id=h.tenant_id AND check_type='GATEWAY' AND target_key='OBS:'||e.gateway_check_id
              ORDER BY check_id DESC LIMIT 1
            ) c ON true
            WHERE h.tenant_id=? AND h.applied_no=? AND h.operation_status='ENDED'
            ORDER BY e.verified_at DESC NULLS LAST LIMIT 2
            """ + (lock ? " FOR SHARE OF e" : ""))
                .params(tenant, end)
                .query((r, n) -> new Candidate(
                        r.getString(1),
                        r.getTimestamp(2) == null ? null : r.getTimestamp(2).toInstant(),
                        r.getBoolean(3)))
                .list();
        var check = rental.execute(tenant, end).orElse(null);
        if (rows.isEmpty()
                || rows.getFirst().verifiedAt() == null
                || (rows.size() > 1
                        && Objects.equals(
                                rows.getFirst().verifiedAt(), rows.getLast().verifiedAt())))
            return new State(end, job, rows.isEmpty(), null, check, false, false);
        var candidate = rows.getFirst();
        var latest = evidence.execute(tenant, end, candidate.id()).orElse(null);
        return new State(
                end,
                job,
                false,
                latest,
                check,
                candidate.observed(),
                prerequisites(tenant, end, Objects.requireNonNull(candidate.verifiedAt())));
    }

    private boolean prerequisites(String tenant, long end, Instant verified) {
        // 대상별 마지막 실패·대기를 이전 성공으로 덮지 않는다. 명시적 0건도 다섯 목록의 대조가 필요하다.
        return jdbc.sql("""
            WITH latest AS (
              SELECT DISTINCT ON (check_type,target_key,legacy_org_id,migration_id) *
              FROM decommission_check_history WHERE tenant_id=:tenant
                AND (check_type IN ('HANDOVER','PRESERVE','READBACK','ACCOUNT_PROOF')
                  OR (check_type='MILEAGE' AND target_key='MILEAGE')
                  OR (check_type='STATISTICS' AND target_key='RENTAL'))
              ORDER BY check_type,target_key,legacy_org_id,migration_id,check_id DESC
            ), accounts AS (SELECT * FROM latest WHERE check_type='ACCOUNT_PROOF' AND end_applied_no=:endNo),
            required AS (
              SELECT jsonb_build_array('MIGRATION',a.end_applied_no,a.legacy_org_id,a.migration_id,k.service,k.work)::text AS key
              FROM accounts a CROSS JOIN (VALUES ('BILLING','MIGRATION'),('RENTAL','MIGRATION'),
                ('PAYMENT','MIGRATION'),('MILEAGE','MIGRATION'),('MILEAGE','ADJUSTMENT')) k(service,work)
            )
            SELECT EXISTS (SELECT FROM tenant t WHERE t.tenant_id=:tenant AND t.applied_status_change_no=:endNo
              AND t.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL
              AND EXISTS (SELECT FROM infrastructure_job j WHERE j.tenant_id=t.tenant_id
                AND j.job_id=t.current_deployment_job_id AND j.job_type='DEPLOY' AND j.status='COMPLETED')
              AND EXISTS (SELECT FROM rental_handover_check r WHERE r.tenant_id=t.tenant_id
                AND r.end_applied_no=:endNo AND r.verified_at>=t.cleanup_completed_at
                AND r.switched_at<=:verified AND NOT EXISTS (SELECT FROM latest
                  WHERE check_type IN ('HANDOVER','ACCOUNT_PROOF','READBACK') AND checked_at>r.switched_at))
              AND cutoffs_verified(t.tenant_id)
              AND EXISTS (SELECT FROM latest WHERE check_type='HANDOVER' AND target_key='ALL')
              AND EXISTS (SELECT FROM latest WHERE check_type='PRESERVE' AND target_key='ALL')
              AND EXISTS (SELECT FROM latest WHERE check_type='HANDOVER' AND target_key='SCOPES'
                AND evidence_ref=(SELECT jsonb_build_array(:endNo,coalesce(jsonb_agg(
                  jsonb_build_array(legacy_org_id,migration_id) ORDER BY legacy_org_id,migration_id),'[]'::jsonb))::text
                  FROM accounts))
              AND NOT EXISTS (SELECT FROM latest WHERE status<>'PASS' OR btrim(target_key)=''
                OR checked_at NOT BETWEEN t.cleanup_completed_at AND :verified)
              AND NOT EXISTS (SELECT key FROM required EXCEPT SELECT target_key FROM latest WHERE check_type='READBACK')
              AND NOT EXISTS (SELECT target_key FROM latest WHERE check_type='READBACK' EXCEPT SELECT key FROM required))
            """)
                .param("tenant", tenant)
                .param("endNo", end)
                .param("verified", Timestamp.from(verified))
                .query(Boolean.class)
                .single();
    }

    enum ObservationStatus {
        MATCHED,
        MISMATCH,
        HELD
    }

    ObservationStatus recordObservation(GatewayEvidence.Observation observed, boolean requirePrevious) {
        var key = observed.key();
        var area = transitions.find(key.tenantId(), true).orElse(null);
        if (area == null || area.applied() != key.endAppliedNo()) return ObservationStatus.HELD;
        var proof = evidence.execute(key.tenantId(), key.endAppliedNo(), key.evidenceId())
                .orElse(null);
        if (proof == null || proof.completion() == null || proof.invalidation() != null) return ObservationStatus.HELD;
        var now = clock.now();
        boolean matches =
                proof.matchesObservation(observed) && !observed.verifiedAt().isAfter(now);
        String target = "OBS:" + proof.gatewayCheckId();
        // 관측 불일치 후에는 같은 증빙을 재사용하지 않는다. 새 증빙으로 다시 확인한다.
        var previous =
                jdbc.sql("""
            SELECT status FROM decommission_check_history WHERE tenant_id=? AND check_type='GATEWAY'
              AND target_key=? ORDER BY check_id DESC LIMIT 1
            """).params(key.tenantId(), target).query(String.class).optional();
        if (requirePrevious && previous.isEmpty() && matches) return ObservationStatus.HELD;
        if (previous.isPresent() && !"PASS".equals(previous.get()))
            return "FAIL".equals(previous.get()) ? ObservationStatus.MISMATCH : ObservationStatus.HELD;
        if (previous.isPresent() && matches) return ObservationStatus.MATCHED;
        jdbc.sql("""
            INSERT INTO decommission_check_history(tenant_id,check_type,target_key,status,evidence_ref,checked_at)
            VALUES(?,'GATEWAY',?,?,?,?)
            """)
                .params(
                        key.tenantId(),
                        target,
                        matches ? "PASS" : "FAIL",
                        observed.observationId(),
                        Timestamp.from(now))
                .update();
        return matches ? ObservationStatus.MATCHED : ObservationStatus.MISMATCH;
    }
}
