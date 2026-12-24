package com.moduta.simulator.application.pg;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.pg.dto.ApprovePaymentCommand;
import com.moduta.simulator.application.pg.dto.ApprovePaymentResult;
import com.moduta.simulator.application.pg.mapper.MockTradeResultMapper;
import com.moduta.simulator.config.PgProperties;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.pg.MockPayment;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-12 결제 승인·취소 응답(승인). 모의 카드로 정한 결과를 기록하고 답한다. */
@Service
@RequiredArgsConstructor
public class ApprovePayment {

    private final MockPaymentRepository payments;
    private final AnomalySettingRepository anomalies;
    private final MockTradeResultMapper mapper;
    private final PgProperties properties;
    private final DatabaseTime databaseTime;

    /**
     * 승인하고 답한다.
     *
     * @return 답할 결과. 비어 있으면 payment에 답하지 않는다
     */
    @Transactional
    public Optional<ApprovePaymentResult> execute(ApprovePaymentCommand command) {
        LogContext.businessId(command.getPaymentId());
        if (anomalies.findPgAnomalies().contains(AnomalyType.ALL_NO_RESPONSE)) {
            return Optional.empty();
        }
        if (!command.getMockCard().isRecorded()) {
            // 기록할 수 없는 카드라 이미 있는 거래와는 언제나 내용이 다르다
            if (payments.findById(command.getPaymentId()).isPresent()) {
                throw new BusinessException(SimulatorErrorCode.SIM_PAYMENT_MISMATCH);
            }
            return Optional.empty();
        }
        MockPayment first = recordFirst(command);
        if (!first.hasSameRequest(command.getAmount(), command.getMockCard())) {
            throw new BusinessException(SimulatorErrorCode.SIM_PAYMENT_MISMATCH);
        }
        return first.isResponded() ? Optional.of(mapper.toApproval(first)) : Optional.empty();
    }

    /** 처음 온 결제 번호면 기록하고, 아니면 처음 기록을 읽는다. */
    private MockPayment recordFirst(ApprovePaymentCommand command) {
        // DB가 마이크로초까지 저장한다. 처음 답과 다시 온 요청의 답이 같도록 먼저 자른다
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        MockPayment requested = MockPayment.create(
                command.getPaymentId(),
                command.getAmount(),
                command.getMockCard(),
                now,
                properties.lateApprovalDelay());
        return payments.insertIfAbsent(requested) == 1
                ? requested
                : payments.findById(command.getPaymentId()).orElseThrow();
    }
}
