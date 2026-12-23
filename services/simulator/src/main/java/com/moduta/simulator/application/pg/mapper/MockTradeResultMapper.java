package com.moduta.simulator.application.pg.mapper;

import com.moduta.simulator.application.pg.dto.ApprovePaymentResult;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.application.pg.dto.GetMockCancelResult;
import com.moduta.simulator.application.pg.dto.GetMockPaymentResult;
import com.moduta.simulator.application.pg.dto.MockCancelRecordResult;
import com.moduta.simulator.application.pg.dto.MockPaymentRecordResult;
import com.moduta.simulator.domain.pg.CancelDeclineReason;
import com.moduta.simulator.domain.pg.MockCancel;
import com.moduta.simulator.domain.pg.MockPayment;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** F-SIM-05·12·13 모의 거래 기록을 응답 값으로 바꾼다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MockTradeResultMapper {

    ApprovePaymentResult toApproval(MockPayment payment);

    /** 취소 누계는 취소 기록이 아니라 원 결제에 있다. 만든 코드가 null인 누계를 받지 못해 직접 쓴다. */
    default CancelPaymentResult toCancellation(MockCancel cancel, @Nullable Integer canceledTotal) {
        @Nullable CancelDeclineReason declineReason = cancel.getDeclineReason();
        return CancelPaymentResult.builder()
                .refundId(cancel.getRefundId())
                .paymentId(cancel.getPaymentId())
                .result(cancel.getResult().name())
                .declineReason(declineReason == null ? null : declineReason.name())
                .cancelAmount(cancel.getCancelAmount())
                .canceledTotal(canceledTotal)
                .processedAt(cancel.getProcessedAt())
                .build();
    }

    GetMockPaymentResult toLookup(MockPayment payment);

    GetMockCancelResult toLookup(MockCancel cancel);

    MockPaymentRecordResult toRecord(MockPayment payment);

    MockCancelRecordResult toRecord(MockCancel cancel);
}
