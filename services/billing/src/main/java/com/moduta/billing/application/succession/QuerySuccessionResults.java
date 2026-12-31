package com.moduta.billing.application.succession;

import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.application.succession.mapper.SuccessionResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.succession.SuccessionRecord;
import com.moduta.billing.domain.succession.SuccessionRequestRepository;
import com.moduta.common.core.error.BusinessException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-23 이용권 승계(저장 결과 조회). 운영 종료 뒤와 철거 전에 번호마다 남긴 결과를 대조하게 한다. 아무것도 바꾸지 않는다(D-BIL-43). */
@Service
@RequiredArgsConstructor
public class QuerySuccessionResults {

    /** 기능명세서 F-BIL-23의 요청당 번호 수(안) */
    private static final int MAX_IDS = 100;

    private static final String NOT_FOUND = "NOT_FOUND";

    private final SuccessionRequestRepository requests;
    private final SuccessionResultMapper mapper;

    /** 물어본 순서대로 번호마다 하나씩 답한다. 다른 지자체의 번호는 기록이 없다고 답한다. */
    @Transactional(readOnly = true)
    public List<SuccessionResult> execute(String tenantId, List<String> successionRequestIds) {
        if (successionRequestIds.size() > MAX_IDS) {
            throw new BusinessException(BillingErrorCode.BIL_TOO_MANY_IDS);
        }
        if (new HashSet<>(successionRequestIds).size() != successionRequestIds.size()) {
            throw new BusinessException(BillingErrorCode.BIL_INVALID_INPUT);
        }
        Map<String, SuccessionRecord> found = requests.findRecords(tenantId, successionRequestIds);
        return successionRequestIds.stream()
                .map(requestId -> toResult(requestId, found.get(requestId)))
                .toList();
    }

    private SuccessionResult toResult(String requestId, @Nullable SuccessionRecord recorded) {
        return recorded != null
                ? mapper.toResult(requestId, recorded)
                : SuccessionResult.builder()
                        .successionRequestId(requestId)
                        .outcome(NOT_FOUND)
                        .build();
    }
}
