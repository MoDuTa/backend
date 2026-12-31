package com.moduta.billing.application.pass;

import com.moduta.billing.application.check.CheckRound;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.billing.domain.pass.PassRefund;
import com.moduta.billing.domain.pass.PassRefundRepository;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(2·4단계 이용권 환불, E1, E2). 신청 1분 뒤에도 결과를 모르는 환불을 같은 번호와 금액으로 payment에 다시 요청한다.
 *
 * <p>같은 환불 사유 번호로는 한 번만 환불되므로 답을 모르면 몇 번이든 다시 부른다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CheckPassRefunds {

    private final PassRefundRepository refunds;
    private final PaymentPort payments;
    private final ApplyPassRefundResult applyPassRefundResult;
    private final CheckRound round;

    public void execute() {
        round.run(startedAt -> refunds.findDueChecks(startedAt, CheckRound.LIMIT_PER_TENANT).stream()
                .map(RefundAttempt::new)
                .toList());
    }

    @RequiredArgsConstructor
    private final class RefundAttempt implements CheckRound.Attempt {

        private final PassRefund refund;

        @Override
        public OpsCaseTarget target() {
            return OpsCaseTarget.PASS_REFUND;
        }

        @Override
        public String id() {
            return refund.getRefundAttemptId();
        }

        @Override
        public String tenantId() {
            return refund.getTenantId();
        }

        @Override
        public CheckPlan plan(OffsetDateTime checkedAt) {
            return refund.planCheck(checkedAt);
        }

        @Override
        public boolean goesFirst(OffsetDateTime checkedAt) {
            return refund.isAlertDue(checkedAt);
        }

        @Override
        public int startIfUnchanged(CheckPlan plan) {
            return refunds.startCheckIfUnchanged(refund, plan);
        }

        @Override
        public void check() {
            payments.requestRefund(
                            refund.getRefundAttemptId(),
                            refund.getPaymentId(),
                            refund.getPaymentItemId(),
                            refund.getAmount())
                    .ifPresent(applyPassRefundResult::execute);
        }

        @Override
        public int markOpsAlertedIfUnchanged(CheckPlan plan, OffsetDateTime alertedAt) {
            return refunds.markOpsAlertedIfUnchanged(refund.getRefundAttemptId(), plan, alertedAt);
        }
    }
}
