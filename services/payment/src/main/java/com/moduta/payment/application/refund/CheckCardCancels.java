package com.moduta.payment.application.refund;

import com.moduta.common.core.log.LogContext;
import com.moduta.payment.application.check.CheckRounds;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancel;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancelRepository;
import com.moduta.payment.domain.refund.RefundRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * F-PAY-07 미결 결제·환불 확인의 3·4단계와 E2의 이상 취소. 카드 취소를 아직 요청하지 않았으면 요청하고, 요청했으면 결과를 조회해 끝낸다.
 *
 * <p>이상 취소는 드물고 시민의 돈이 묶여 있으므로 먼저 본다.
 */
@Service
@RequiredArgsConstructor
public class CheckCardCancels {

    private final AbnormalCancelRepository abnormalCancels;
    private final AbnormalCancellation abnormalCancellation;
    private final RefundRepository refunds;
    private final RefundCancellation refundCancellation;
    private final CheckRounds rounds;

    public void execute() {
        CheckRounds.Round round = rounds.start();
        List<AbnormalCancel> dueCancels = abnormalCancels.findDueChecks(round.startedAt(), CheckRounds.LIMIT);
        round.run(
                dueCancels,
                cancel -> {
                    LogContext.businessId(cancel.getCancelId());
                    abnormalCancellation.check(cancel);
                },
                abnormalCancellation::postpone);
        round.run(
                refunds.findDueChecks(round.startedAt(), CheckRounds.LIMIT - dueCancels.size()),
                refund -> {
                    LogContext.businessId(refund.getRefundId());
                    refundCancellation.check(refund);
                },
                refundCancellation::postpone);
    }
}
