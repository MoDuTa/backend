package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_FORBIDDEN;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_TENANT_ENDED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_TENANT_NOT_ENDED;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** R-RPT-01 지자체·중앙 관리자 역할, 소속 지자체, 운영 종료 확정 여부에 따른 접근 제어. */
@Component
@RequiredArgsConstructor
public class ReportAccessGuard {

    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final DeploymentNames deploymentNames;

    public void checkAdminAccess(AdminAccessScope scope, UserRole role, @Nullable TenantId userTenantId) {
        if (scope == AdminAccessScope.TENANT_ADMIN) {
            if (role != UserRole.TENANT_MASTER && role != UserRole.TENANT_GENERAL) {
                throw new BusinessException(RPT_FORBIDDEN);
            }
            TenantId deployedTenantId = deploymentNames.tenantId().orElseThrow();
            if (!deployedTenantId.equals(userTenantId)) {
                throw new BusinessException(RPT_FORBIDDEN);
            }
            if (isTenantEnded()) {
                throw new BusinessException(RPT_TENANT_ENDED);
            }
            return;
        }

        if (role != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(RPT_FORBIDDEN);
        }
        if (!isTenantEnded()) {
            throw new BusinessException(RPT_TENANT_NOT_ENDED);
        }
    }

    public void checkCentralSummaryAccess(UserRole role) {
        if (role != UserRole.CENTRAL_MASTER && role != UserRole.CENTRAL_GENERAL) {
            throw new BusinessException(RPT_FORBIDDEN);
        }
    }

    private boolean isTenantEnded() {
        return tenantSnapshotRepository
                .findSingleton()
                .map(TenantSnapshot::isEnded)
                .orElse(false);
    }
}
