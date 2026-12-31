package com.moduta.tenant.application.tenant;

import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-12 정리 확인. 두 인프라 GET과 Gateway 증빙 대조는 이 조회에서 Tenant DB만 읽는다. */
@Service
@RequiredArgsConstructor
public class GetRentalHandoverCheck {
    private final RentalHandoverChecks checks;

    @Transactional(readOnly = true)
    public Optional<RentalHandoverCheck> execute(String tenantId, long endAppliedNo) {
        return checks.current(tenantId, endAppliedNo, false).map(RentalHandoverChecks.Row::check);
    }
}
