package com.moduta.billing.application.pass;

import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.application.pass.mapper.PassUsageResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.pass.PassRepository;
import com.moduta.billing.domain.pass.PassUsage;
import com.moduta.billing.domain.pass.PassUsageRepository;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시(2번 쓰임). 같은 요청의 진행 결과를 답하고 아무것도 바꾸지 않는다. */
@Service
@RequiredArgsConstructor
public class GetPassUsage {

    private final PassUsageRepository usages;
    private final PassRepository passes;
    private final PassUsageResultMapper mapper;

    @Transactional(readOnly = true)
    public PassUsageResult execute(String rentRequestId, String tenantId) {
        LogContext.businessId(rentRequestId);
        PassUsage usage = usages.findByRentRequestIdAndTenantId(rentRequestId, tenantId)
                .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_USAGE_NOT_FOUND));
        return mapper.toResult(usage, passes.findById(usage.getPassId()).orElseThrow());
    }
}
