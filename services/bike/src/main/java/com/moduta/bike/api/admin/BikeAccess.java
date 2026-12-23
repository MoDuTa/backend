package com.moduta.bike.api.admin;

import static com.moduta.bike.domain.BikeError.BIK_ACCESS_DENIED;
import static com.moduta.common.core.user.UserRole.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-BIK-01·02 지역 관리자와 중앙 조회 역할을 구분한다. */
@Component
@RequiredArgsConstructor
public class BikeAccess {
    private final DeploymentNames deployment;

    void local(CurrentUser user) {
        if ((user.role() != TENANT_MASTER && user.role() != TENANT_GENERAL)
                || !deployment.tenantId().orElseThrow().equals(user.tenantId())) {
            throw new BusinessException(BIK_ACCESS_DENIED);
        }
    }

    public void central(CurrentUser user) {
        if (user.role() != CENTRAL_MASTER && user.role() != CENTRAL_GENERAL) {
            throw new BusinessException(BIK_ACCESS_DENIED);
        }
    }
}
