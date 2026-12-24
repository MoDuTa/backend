package com.moduta.simulator.application.pg;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.application.pg.mapper.MockTradeResultMapper;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-13 거래 조회 응답(승인 확인). 아직 보이지 않는 늦은 승인은 거래 없음으로 답한다. */
@Service
@RequiredArgsConstructor
public class GetMockPayment {

    private final MockPaymentRepository payments;
    private final AnomalySettingRepository anomalies;
    private final MockTradeResultMapper mapper;
    private final DatabaseTime databaseTime;

    /**
     * 승인 기록을 답한다.
     *
     * @return 답할 결과. 비어 있으면 payment에 답하지 않는다
     */
    @Transactional(readOnly = true)
    public Optional<GetMockPaymentResult> execute(String paymentId) {
        LogContext.businessId(paymentId);
        if (anomalies.findPgAnomalies().contains(AnomalyType.ALL_NO_RESPONSE)) {
            return Optional.empty();
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        return Optional.of(payments.findById(paymentId)
                .filter(payment -> payment.isVisibleAt(now))
                .map(mapper::toLookup)
                .orElseGet(() -> GetMockPaymentResult.builder()
                        .paymentId(paymentId)
                        .result("NOT_FOUND")
                        .build()));
    }
}
