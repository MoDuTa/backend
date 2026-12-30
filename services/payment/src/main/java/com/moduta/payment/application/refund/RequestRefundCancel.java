package com.moduta.payment.application.refund;

import com.moduta.common.core.log.LogContext;
import com.moduta.payment.domain.refund.RefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-PAY-06 결제 환불의 4~5단계. 접수한 환불의 카드 취소를 처음 요청한다. 하지 못했으면 1분 뒤 F-PAY-07이 이어 한다. */
@Service
@RequiredArgsConstructor
public class RequestRefundCancel {

    private final RefundRepository refunds;
    private final RefundCancellation cancellation;

    public void execute(String refundId) {
        LogContext.businessId(refundId);
        refunds.findByRefundId(refundId)
                .filter(refund -> refund.isProcessing() && refund.getCancelRequestedAt() == null)
                .ifPresent(cancellation::request);
    }

    /** 카드 취소가 필요한 환불을 접수했다. 커밋한 뒤에 받아야 한다. */
    public record Requested(String refundId) {}
}
