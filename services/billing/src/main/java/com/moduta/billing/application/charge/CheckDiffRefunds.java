package com.moduta.billing.application.charge;

import com.moduta.billing.application.check.CheckRound;
import com.moduta.billing.application.opscase.DiffRefundCaseRecorder;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.CheckPlan;
import com.moduta.billing.domain.charge.DiffRefund;
import com.moduta.billing.domain.charge.DiffRefundRepository;
import com.moduta.billing.domain.opscase.OpsCaseTarget;
import com.moduta.common.persistence.DatabaseTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * F-BIL-21 미결 결제·환불 상태 확인(3·4단계 차액 환불, E1, E2). 저장해 둔 차액 환불을 payment에 요청하고, 결과를 모르면 같은 번호로 다시 요청한다.
 *
 * <p>같은 환불 사유 번호로는 한 번만 환불되므로 답을 모르면 몇 번이든 다시 부른다. payment를 부르는 동안에는 트랜잭션을 쥐지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CheckDiffRefunds {

    private final DiffRefundRepository diffRefunds;
    private final PaymentPort payments;
    private final ApplyDiffRefundResult applyDiffRefundResult;
    private final DatabaseTime databaseTime;
    private final CheckRound round;
    private final DiffRefundCaseRecorder diffRefundCases;

    public void execute() {
        round.run(startedAt -> diffRefunds.findDueChecks(startedAt, CheckRound.LIMIT_PER_TENANT).stream()
                .map(RefundAttempt::new)
                .toList());
    }

    @RequiredArgsConstructor
    private final class RefundAttempt implements CheckRound.Attempt {

        private final DiffRefund refund;

        @Override
        public OpsCaseTarget target() {
            return OpsCaseTarget.DIFF_REFUND;
        }

        @Override
        public String id() {
            return refund.getRefundReasonId();
        }

        @Override
        public String tenantId() {
            return refund.getTenantId();
        }

        @Override
        public CheckPlan plan(OffsetDateTime checkedAt) {
            return refund.planCheck(checkedAt);
        }

        /** 20분은 처음 요청한 때부터 세므로, 요청하지 않은 건이 밀리면 경보도 그만큼 늦어진다. */
        @Override
        public boolean goesFirst(OffsetDateTime checkedAt) {
            return refund.getRequestedAt() == null || refund.isAlertDue(checkedAt);
        }

        @Override
        public int startIfUnchanged(CheckPlan plan) {
            OffsetDateTime now =
                    databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
            return diffRefunds.requestIfUnchanged(refund, now, plan);
        }

        @Override
        public void check() {
            payments.requestRefund(
                            refund.getRefundReasonId(),
                            refund.getPaymentId(),
                            refund.getPaymentItemId(),
                            refund.getAmount())
                    .ifPresent(applyDiffRefundResult::execute);
        }

        @Override
        public int markOpsAlertedIfUnchanged(CheckPlan plan, OffsetDateTime alertedAt) {
            return diffRefunds.markOpsAlertedIfUnchanged(refund.getRefundReasonId(), plan, alertedAt);
        }

        @Override
        public void alertOperator(OffsetDateTime alertedAt) {
            if (refund.needsOperatorAlert()) {
                diffRefundCases.alertUnconfirmed(refund, alertedAt);
            }
        }
    }
}
