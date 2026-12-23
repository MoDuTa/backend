package com.moduta.bike.application;

import com.moduta.bike.application.port.TenantSource;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.core.deployment.DeploymentNames;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-10 사본 누락·변경 누락과 일일 대조의 원본 호출을 트랜잭션 밖에서 실행한다. */
@Service
@RequiredArgsConstructor
public class ReconcileTenantStatus {
    private final TenantBikeRepository states;
    private final TenantSource source;
    private final TenantStatusInput input;
    private final ApplyTenantStatus apply;
    private final DeploymentNames deployment;

    public void execute(boolean force) {
        if (states.blocked()) return;
        if (!force && states.state().filter(s -> !s.recheck()).isPresent()) return;
        String region = deployment.tenantId().orElseThrow().value();
        apply.execute(input.source(source.status(), region).update());
    }
}
