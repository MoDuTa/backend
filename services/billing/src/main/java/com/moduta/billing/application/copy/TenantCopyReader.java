package com.moduta.billing.application.copy;

import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.copy.TenantSnapshot;
import com.moduta.billing.domain.copy.TenantSnapshotRepository;
import com.moduta.common.core.error.BusinessException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** 구매와 안내의 판정에 쓸 지자체 사본을 읽는다. 판정하면서 tenant를 부르지 않는다(D-BIL-22). */
@Component
@RequiredArgsConstructor
public class TenantCopyReader {

    private final TenantSnapshotRepository snapshots;
    private final ApplicationEventPublisher events;

    /** 사본에 없는 지자체면 거절하고, 응답과 따로 사본을 채우게 한다(D-BIL-61). */
    public TenantSnapshot require(String tenantId) {
        return requireStatus(tenantId, snapshots.find(tenantId));
    }

    /** {@link #require}와 같고, 커밋할 때까지 다음 상태가 적용되지 못하게 잡는다. 판정한 트랜잭션에서 이용권을 발급할 때 쓴다. */
    public TenantSnapshot requireForShare(String tenantId) {
        return requireStatus(tenantId, snapshots.findForShare(tenantId));
    }

    private TenantSnapshot requireStatus(String tenantId, Optional<TenantSnapshot> found) {
        Optional<TenantSnapshot> snapshot = found.filter(TenantSnapshot::hasStatus);
        if (snapshot.isEmpty()) {
            events.publishEvent(new FillMissingTenantCopy.Requested(tenantId));
            throw new BusinessException(BillingErrorCode.BIL_TENANT_COPY_MISSING);
        }
        return snapshot.get();
    }
}
