package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.tenant.application.tenant.dto.DeploymentEligibilityResult;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-TNT-17 지역 서비스 배포 결과 반영. 실행·재시도 직전 현재 배포를 확인한다. */
@Service
@RequiredArgsConstructor
public class CheckDeploymentEligibility {
    private final JdbcClient jdbc;

    public DeploymentEligibilityResult execute(String tenantId, String jobId) {
        TenantRegistration.id(tenantId);
        if (!jobId.matches("[A-Za-z0-9_-]{1,40}")) throw TNT_INVALID_INPUT.failure();

        // 한 문장의 스냅샷과 시각으로 종료 예약까지 판정한다. 요청 작업의 소속은 따로 조회하지 않는다.
        try {
            return jdbc.sql("""
                    SELECT j.job_id, statement_timestamp() AS checked_at,
                        CASE
                            WHEN j.job_id IS DISTINCT FROM :jobId THEN 'JOB_MISMATCH'
                            WHEN j.status <> 'WAITING' OR t.deployment_status <> 'WAITING' THEN 'JOB_NOT_WAITING'
                            WHEN t.operation_status = 'ENDED'
                                OR EXISTS (SELECT 1 FROM status_reservation r WHERE r.tenant_id = t.tenant_id
                                    AND r.status = 'RESERVED' AND r.target_status = 'ENDED'
                                    AND r.effective_at <= statement_timestamp())
                                OR EXISTS (SELECT 1 FROM decommission_check_history h WHERE h.tenant_id = t.tenant_id)
                                OR EXISTS (SELECT 1 FROM infrastructure_job x WHERE x.tenant_id = t.tenant_id
                                    AND x.job_type = 'TEARDOWN') THEN 'TENANT_ENDED'
                            WHEN j.cancel_requested_at IS NOT NULL THEN 'DEPLOYMENT_CANCELLED'
                        END AS reason_code
                    FROM tenant t LEFT JOIN infrastructure_job j
                        ON j.tenant_id = t.tenant_id AND j.job_id = t.current_deployment_job_id AND j.job_type = 'DEPLOY'
                    WHERE t.tenant_id = :tenantId
                    """)
                    .param("tenantId", tenantId)
                    .param("jobId", jobId)
                    .query((rs, row) -> DeploymentEligibilityResult.builder()
                            .tenantId(tenantId)
                            .jobId(jobId)
                            .currentJobId(rs.getString("job_id"))
                            .reasonCode(rs.getString("reason_code"))
                            .checkedAt(rs.getObject("checked_at", OffsetDateTime.class)
                                    .toInstant())
                            .build())
                    .optional()
                    .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
        } catch (DataAccessException failure) {
            throw TNT_SOURCE_UNAVAILABLE.failure();
        }
    }
}
