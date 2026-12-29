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
        Optional<TenantSnapshot> snapshot = snapshots.find(tenantId).filter(TenantSnapshot::hasStatus);
        if (snapshot.isEmpty()) {
            events.publishEvent(new FillMissingTenantCopy.Requested(tenantId));
            throw new BusinessException(BillingErrorCode.BIL_TENANT_COPY_MISSING);
        }
        return snapshot.get();
    }
}
