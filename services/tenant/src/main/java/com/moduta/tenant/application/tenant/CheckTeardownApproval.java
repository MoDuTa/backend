package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.tenant.dto.TeardownApprovalResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-12 정리 확인. API-TNT-34는 하나의 DB 스냅샷만 읽고 승인을 생성하지 않는다. */
@Service
@RequiredArgsConstructor
public class CheckTeardownApproval {
    private final TenantTransitions transitions;
    private final TeardownChecks checks;
    private final DatabaseTime time;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 3)
    public TeardownApprovalResult execute(String tenantId, String jobId) {
        TenantRegistration.id(tenantId);
        if (!jobId.matches("[A-Za-z0-9_-]{1,40}")) throw TNT_INVALID_INPUT.failure();
        var now = time.now();
        var area = transitions.area(tenantId, false);
        var result =
                TeardownApprovalResult.builder().tenantId(tenantId).jobId(jobId).checkedAt(now);
        var job = checks.job(tenantId, false);
        if (!jobId.equals(job.id()) || !job.linked())
            return result.reasonCode("JOB_MISMATCH").build();
        if (!job.waiting()) return result.reasonCode("JOB_NOT_WAITING").build();

        var state = checks.current(tenantId, area.applied(), job, false);
        var check = state.check();
        if (check != null && !check.freshAt(now)) result.refreshAfterResponse(check);
        var reason = state.denial(now);
        if (reason != null) return result.reasonCode(reason).build();
        var key = java.util.Objects.requireNonNull(state.latest()).key();
        return result.evidenceId(key.evidenceId())
                .endAppliedNo(key.endAppliedNo())
                .verifyRound(key.verifyRound())
                .build();
    }
}
