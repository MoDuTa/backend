package com.moduta.simulator.application.pg;

import com.moduta.common.core.log.LogContext;
import com.moduta.simulator.application.pg.dto.GetMockCancelResult;
import com.moduta.simulator.application.pg.mapper.MockTradeResultMapper;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.pg.MockCancelRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-13 거래 조회 응답(취소 확인). 답하지 않은 취소도 기록한 결과로 답한다. */
@Service
@RequiredArgsConstructor
public class GetMockCancel {

    private final MockCancelRepository cancels;
    private final AnomalySettingRepository anomalies;
    private final MockTradeResultMapper mapper;

    /**
     * 취소 기록을 답한다.
     *
     * @return 답할 결과. 비어 있으면 payment에 답하지 않는다
     */
    @Transactional(readOnly = true)
    public Optional<GetMockCancelResult> execute(String refundId) {
        LogContext.businessId(refundId);
        if (anomalies.findPgAnomalies().contains(AnomalyType.ALL_NO_RESPONSE)) {
            return Optional.empty();
        }
        return Optional.of(cancels.findById(refundId)
                .map(mapper::toLookup)
                .orElseGet(() -> GetMockCancelResult.builder()
                        .refundId(refundId)
                        .result("NOT_FOUND")
                        .build()));
    }
}
