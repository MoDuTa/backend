package com.moduta.payment.application.payment;

import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.check.CheckRounds;
import com.moduta.payment.application.port.AlertPort;
import com.moduta.payment.application.port.AlertPort.OpsAlert;
import com.moduta.payment.application.port.AlertPort.OpsAlertType;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancel;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancelRepository;
import com.moduta.payment.domain.check.CheckInterval;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.history.StatusHistory;
import com.moduta.payment.domain.history.StatusHistoryRepository;
import com.moduta.payment.domain.payment.FailReason;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-PAY-07 미결 결제·환불 확인의 2단계와 E2의 재조회. 결제 시뮬레이터의 거래를 조회해 승인 중인 결제를 끝내고, 거래 없음으로 끝낸 결제에 늦은
 * 승인이 있는지 본다.
 *
 * <p>조회하는 동안에는 트랜잭션을 쥐지 않는다. 결과는 읽은 상태가 그대로일 때만 저장하므로 두 pod가 같은 결제를 보아도 한 번만 반영된다.
 */
@Service
@RequiredArgsConstructor
public class CheckApprovals {

    private final PaymentRepository payments;
    private final PaymentStatusRecorder recorder;
    private final AbnormalCancelRepository abnormalCancels;
    private final StatusHistoryRepository histories;
    private final SimulatorPort simulator;
    private final AlertPort alerts;
    private final BusinessNumbers numbers;
    private final CheckRounds rounds;
    private final DatabaseNow now;
    private final TransactionTemplate transaction;

    public void execute() {
        CheckRounds.Round round = rounds.start();
        round.run(payments.findDueChecks(round.startedAt(), CheckRounds.LIMIT), this::check, this::postpone);
    }

    private void check(Payment payment) {
        LogContext.businessId(payment.getPaymentId());
        OffsetDateTime checkedAt = now.get();
        ApprovalLookupResult approval = simulator.findApproval(payment.getPaymentId());
        if (approval == ApprovalLookupResult.UNKNOWN) {
            postpone(payment);
        } else if (payment.isApproving()) {
            confirm(payment, approval, checkedAt);
        } else {
            finishLateCheck(payment, approval);
        }
    }

    private void confirm(Payment payment, ApprovalLookupResult approval, OffsetDateTime checkedAt) {
        if (approval == ApprovalLookupResult.APPROVED) {
            close(payment, PaymentStatus.SUCCEEDED, null);
        } else if (approval == ApprovalLookupResult.DECLINED) {
            close(payment, PaymentStatus.FAILED, FailReason.DECLINED);
        } else if (payment.isNoTransactionSettledAt(checkedAt)) {
            close(payment, PaymentStatus.FAILED, FailReason.NO_TRANSACTION);
        } else {
            postpone(payment);
        }
    }

    private void close(Payment payment, PaymentStatus result, @Nullable FailReason failReason) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime closedAt = now.get();
            OffsetDateTime lateCheckAt =
                    failReason == FailReason.NO_TRANSACTION ? closedAt.plus(Payment.LATE_CHECK_DELAY) : null;
            if (payments.closeApproving(payment, result, failReason, lateCheckAt, closedAt) == 0) {
                return;
            }
            Payment closed = payments.findByPaymentIdAndTenantId(payment.getPaymentId(), payment.getTenantId())
                    .orElseThrow();
            recorder.record(closed, PaymentStatus.APPROVING, ActorType.SYSTEM, closedAt);
        });
    }

    /** 늦은 승인이 있으면 취소 번호를 먼저 저장한다. 취소는 {@code CheckCardCancels}가 하고 결제 상태는 바꾸지 않는다(E2). */
    private void finishLateCheck(Payment payment, ApprovalLookupResult approval) {
        transaction.executeWithoutResult(status -> {
            if (approval == ApprovalLookupResult.APPROVED) {
                AbnormalCancel cancel = AbnormalCancel.detect(payment, numbers.next(), now.get());
                if (abnormalCancels.insertIfAbsent(cancel) == 1) {
                    histories.save(StatusHistory.create(cancel, null, cancel.getResult(), cancel.getDetectedAt()));
                }
            }
            payments.finishLateCheck(payment);
        });
    }

    /** 5단계. 결과를 몰라 다음 확인 시각을 정하고, 10회나 20분을 넘었으면 ROOT에 한 번 알린다(E1, E3). */
    private void postpone(Payment payment) {
        transaction.executeWithoutResult(status -> {
            int checkCount = payment.getCheckCount() + 1;
            OffsetDateTime checkedAt = now.get();
            OffsetDateTime nextCheckAt = CheckInterval.nextCheckAt(checkCount, payment.unresolvedSince(), checkedAt);
            int changed = payment.isApproving()
                    ? payments.postponeCheck(payment, nextCheckAt)
                    : payments.postponeLateCheck(payment, nextCheckAt);
            if (changed == 1
                    && CheckInterval.needsAlert(checkCount, payment.unresolvedSince(), checkedAt)
                    && payments.markAlerted(payment, checkedAt) == 1) {
                alerts.requestOpsAlert(new OpsAlert(
                        OpsAlertType.PAY_PAYMENT_UNRESOLVED,
                        payment.getTenantId(),
                        payment.getPaymentId(),
                        payment.getPaymentId(),
                        checkedAt,
                        Map.of(
                                "paymentId", payment.getPaymentId(),
                                "amount", payment.getCardAmount(),
                                "checkCount", checkCount)));
            }
        });
    }
}
