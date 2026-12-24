package com.moduta.simulator.application.pg;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.application.pg.dto.GetMockTransactionsResult;
import com.moduta.simulator.application.pg.mapper.MockTradeResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.pg.MockCancel;
import com.moduta.simulator.domain.pg.MockCancelRepository;
import com.moduta.simulator.domain.pg.MockPayment;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-05 시뮬레이터 상태 조회(모의 거래). 재현과 늦은 승인에 상관없이 저장된 기록을 그대로 답한다. */
@Service
@RequiredArgsConstructor
public class GetMockTransactions {

    private final MockPaymentRepository payments;
    private final MockCancelRepository cancels;
    private final MockTradeResultMapper mapper;

    /**
     * 결제 번호나 환불 번호 하나로 찾는다.
     *
     * @throws BusinessException 둘 다 없거나 둘 다 있을 때
     */
    @Transactional(readOnly = true)
    public GetMockTransactionsResult execute(@Nullable String paymentId, @Nullable String refundId) {
        if (paymentId != null && refundId == null) {
            return toResult(
                    payments.findById(paymentId), cancels.findByPaymentIdOrderByProcessedAtAscRefundIdAsc(paymentId));
        }
        if (refundId != null && paymentId == null) {
            Optional<MockCancel> cancel = cancels.findById(refundId);
            return toResult(
                    cancel.flatMap(found -> payments.findById(found.getPaymentId())),
                    cancel.stream().toList());
        }
        throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
    }

    private GetMockTransactionsResult toResult(Optional<MockPayment> payment, List<MockCancel> cancels) {
        return GetMockTransactionsResult.builder()
                .payment(payment.map(mapper::toRecord).orElse(null))
                .cancels(cancels.stream().map(mapper::toRecord).toList())
                .build();
    }
}
