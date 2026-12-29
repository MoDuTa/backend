package com.moduta.payment.application.refund;

import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.port.AlertPort;
import com.moduta.payment.application.port.AlertPort.OpsAlert;
import com.moduta.payment.application.port.AlertPort.OpsAlertType;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.refund.CardCancelFlow.CardCancel;
import com.moduta.payment.domain.check.CheckInterval;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.refund.DeclineReason;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundRepository;
import com.moduta.payment.domain.refund.RefundStatus;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 처리 중인 환불의 카드 취소와 그 결과의 반영. 접수한 직후의 요청(F-PAY-06)과 주기 확인(F-PAY-07)이 함께 쓴다. */
@Component
@RequiredArgsConstructor
class RefundCancellation {

    private final RefundRepository refunds;
    private final PaymentItemRepository items;
    private final RefundStatusRecorder recorder;
    private final CardCancelFlow flow;
    private final AlertPort alerts;
    private final DatabaseNow now;
    private final TransactionTemplate transaction;

    /** 처음 요청한다. 결과를 모르면 처리 중으로 두고, 1분 뒤 주기 확인이 이어 본다(F-PAY-06 E3). */
    void request(Refund refund) {
        flow.request(toCardCancel(refund), at -> markRequested(refund, at)).ifPresent(result -> apply(refund, result));
    }

    /** 요청하지 않았으면 요청하고, 요청했으면 결과를 조회한다(F-PAY-07 3·4단계). */
    void check(Refund refund) {
        flow.check(toCardCancel(refund), at -> markRequested(refund, at)).ifPresent(result -> {
            if (!apply(refund, result)) {
                postpone(refund);
            }
        });
    }

    /** 결과를 몰라 다음 확인 시각을 정하고, 10회나 20분을 넘었으면 ROOT에 한 번 알린다(F-PAY-07 E1, E3). */
    void postpone(Refund refund) {
        transaction.executeWithoutResult(status -> {
            int checkCount = refund.getCheckCount() + 1;
            OffsetDateTime checkedAt = now.get();
            if (refunds.postpone(refund, CheckInterval.nextCheckAt(checkCount, refund.getAcceptedAt(), checkedAt)) == 1
                    && CheckInterval.needsAlert(checkCount, refund.getAcceptedAt(), checkedAt)
                    && refunds.markAlerted(refund, checkedAt) == 1) {
                alerts.requestOpsAlert(new OpsAlert(
                        OpsAlertType.PAY_REFUND_UNRESOLVED,
                        refund.getTenantId(),
                        refund.getPaymentId(),
                        refund.getRefundId(),
                        checkedAt,
                        Map.of(
                                "paymentId", refund.getPaymentId(),
                                "refundId", refund.getRefundId(),
                                "amount", refund.getCardCancelAmount(),
                                "checkCount", checkCount)));
            }
        });
    }

    /** @return 결과를 알면 true */
    private boolean apply(Refund refund, CardCancelResult result) {
        return switch (result.outcome()) {
            case CANCELED -> {
                complete(refund);
                yield true;
            }
            case DECLINED -> {
                fail(refund, result.declineReason());
                yield true;
            }
            case NOT_FOUND, UNKNOWN -> false;
        };
    }

    private void complete(Refund refund) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime completedAt = now.get();
            if (refunds.complete(refund, completedAt) == 1) {
                recorder.record(reload(refund), RefundStatus.PROCESSING, ActorType.SYSTEM, completedAt);
            }
        });
    }

    /** 실패로 끝내고 접수할 때 예약한 금액을 항목 잔액에 돌려놓는다(F-PAY-06 E2, D-PAY-17). */
    private void fail(Refund refund, @Nullable DeclineReason declineReason) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime failedAt = now.get();
            if (refunds.fail(refund, declineReason, failedAt) == 1) {
                items.releaseRefund(
                        refund.getPaymentItemId(),
                        refund.getTenantId(),
                        refund.getCardCancelAmount(),
                        refund.getMileageRestoreAmount());
                recorder.record(reload(refund), RefundStatus.PROCESSING, ActorType.SYSTEM, failedAt);
            }
        });
    }

    private boolean markRequested(Refund refund, OffsetDateTime requestedAt) {
        return Boolean.TRUE.equals(transaction.execute(status ->
                refunds.markCancelRequested(refund, requestedAt, requestedAt.plus(CheckInterval.SETTLED)) == 1));
    }

    private Refund reload(Refund refund) {
        return refunds.findByRefundId(refund.getRefundId()).orElseThrow();
    }

    private static CardCancel toCardCancel(Refund refund) {
        return new CardCancel(
                refund.getRefundId(),
                refund.getPaymentId(),
                refund.getCardCancelAmount(),
                refund.getCancelRequestedAt());
    }
}
