package com.moduta.rental.regional.application.anomaly;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 관리자 예외 목록의 권한(R-RNT-13). 역할은 Gateway가 보고, 지자체가 운영 종료했는지는 여기서 본다. */
@Component
@RequiredArgsConstructor
class ExceptionAccess {

    private final TenantSnapshotRepository tenants;

    /** 운영 종료 전에는 지자체 관리자만, 종료한 뒤에는 중앙 MASTER만 쓴다. 상태 사본이 없으면 종료 전으로 본다. */
    void check(boolean isCentralMaster, OffsetDateTime now) {
        boolean isEnded =
                tenants.find().filter(snapshot -> snapshot.isEnded(now)).isPresent();
        if (isEnded != isCentralMaster) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
