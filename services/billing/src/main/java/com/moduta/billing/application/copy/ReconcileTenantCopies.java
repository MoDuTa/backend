package com.moduta.billing.application.copy;

import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.ListedTenant;
import com.moduta.billing.domain.copy.TenantName;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(4단계). 하루 한 번 모든 지자체의 이름과 상태를 tenant와 맞춰 놓친 이벤트를 채운다.
 *
 * <p>tenant는 트랜잭션 밖에서 부른다. 받은 값은 이벤트와 같은 기능으로 지자체마다 반영하므로 도중에 멈추거나 두 pod가 함께 돌아도 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileTenantCopies {

    private final TenantPort tenantPort;
    private final ApplyTenantName applyTenantName;
    private final ApplyTenantStatus applyTenantStatus;

    public void execute() {
        List<ListedTenant> tenants;
        try {
            tenants = tenantPort.listTenants();
        } catch (RuntimeException e) {
            log.warn("지자체 목록을 받지 못해 지금 사본을 두고 다음 대조에서 다시 합니다", e);
            return;
        }
        for (ListedTenant tenant : tenants) {
            @Nullable TenantName name = tenant.name();
            if (name != null) {
                keepOnFailure(tenant.tenantId(), () -> applyTenantName.execute(name));
            }
            keepOnFailure(
                    tenant.tenantId(),
                    () -> tenantPort.findStatus(tenant.tenantId()).ifPresent(applyTenantStatus::execute));
        }
    }

    /** 이름과 상태, 지자체마다 따로 맞춰 하나가 실패해도 나머지를 계속한다. */
    private static void keepOnFailure(String tenantId, Runnable reconcile) {
        try {
            reconcile.run();
        } catch (RuntimeException e) {
            log.warn("지자체 사본을 맞추지 못해 지금 사본을 두고 다음 대조에서 다시 합니다: {}", tenantId, e);
        }
    }
}
