package com.moduta.payment.application.refund;

import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.port.AlertPort;
import com.moduta.payment.application.port.AlertPort.OpsAlert;
import com.moduta.payment.application.port.AlertPort.OpsAlertType;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.refund.CardCancelFlow.CardCancel;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancel;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancelRepository;
import com.moduta.payment.domain.abnormalcancel.AbnormalCancelResult;
import com.moduta.payment.domain.check.CheckInterval;
import com.moduta.payment.domain.history.StatusHistory;
import com.moduta.payment.domain.history.StatusHistoryRepository;
import com.moduta.payment.domain.refund.DeclineReason;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 이상 취소의 카드 취소와 그 결과의 반영(F-PAY-07 E2). 환불이 아니므로 결제 상태를 바꾸거나 환불 이벤트를 보내지 않는다(D-PAY-04). */
@Component
@RequiredArgsConstructor
class AbnormalCancellation {

    private final AbnormalCancelRepository cancels;
    private final StatusHistoryRepository histories;
    private final CardCancelFlow flow;
    private final AlertPort alerts;
    private final DatabaseNow now;
    private final TransactionTemplate transaction;

    /** 요청하지 않았으면 요청하고, 요청했으면 결과를 조회한다. */
    void check(AbnormalCancel cancel) {
        CardCancel cardCancel = new CardCancel(
                cancel.getCancelId(), cancel.getPaymentId(), cancel.getAmount(), cancel.getCancelRequestedAt());
        flow.check(cardCancel, at -> markRequested(cancel, at)).ifPresent(result -> apply(cancel, result));
    }

    /** 결과를 몰라 다음 확인 시각을 정하고, 10회나 20분을 넘었으면 ROOT에 한 번 알린다(F-PAY-07 E1, D-PAY-20). */
    void postpone(AbnormalCancel cancel) {
        transaction.executeWithoutResult(status -> {
            int checkCount = cancel.getCheckCount() + 1;
            OffsetDateTime checkedAt = now.get();
            if (cancels.postpone(cancel, CheckInterval.nextCheckAt(checkCount, cancel.getDetectedAt(), checkedAt)) == 1
                    && CheckInterval.needsAlert(checkCount, cancel.getDetectedAt(), checkedAt)
                    && cancels.markAlerted(cancel, checkedAt) == 1) {
                alert(OpsAlertType.PAY_ABNORMAL_CANCEL_UNRESOLVED, cancel, checkedAt, Map.of("checkCount", checkCount));
            }
        });
    }

    private void apply(AbnormalCancel cancel, CardCancelResult result) {
        switch (result.outcome()) {
            case CANCELED -> close(cancel, AbnormalCancelResult.CANCELED, null);
            case DECLINED -> close(cancel, AbnormalCancelResult.REJECTED, result.declineReason());
            case NOT_FOUND, UNKNOWN -> postpone(cancel);
        }
    }

    /** 결과가 정해진 이때 한 번 알린다(D-PAY-22). 거절이면 다시 요청하지 않는다(D-PAY-16). */
    private void close(AbnormalCancel cancel, AbnormalCancelResult result, @Nullable DeclineReason declineReason) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime closedAt = now.get();
            if (cancels.close(cancel, result, declineReason, closedAt) == 0) {
                return;
            }
            histories.save(StatusHistory.create(cancel, AbnormalCancelResult.PENDING, result, closedAt));
            alert(
                    result == AbnormalCancelResult.CANCELED
                            ? OpsAlertType.PAY_ABNORMAL_CANCELED
                            : OpsAlertType.PAY_ABNORMAL_CANCEL_REJECTED,
                    cancel,
                    closedAt,
                    declineReason == null ? Map.of() : Map.of("declineReason", declineReason.name()));
        });
    }

    private void alert(OpsAlertType type, AbnormalCancel cancel, OffsetDateTime at, Map<String, ?> details) {
        Map<String, Object> params = new HashMap<>(details);
        params.put("paymentId", cancel.getPaymentId());
        params.put("amount", cancel.getAmount());
        alerts.requestOpsAlert(
                new OpsAlert(type, cancel.getTenantId(), cancel.getPaymentId(), cancel.getPaymentId(), at, params));
    }

    private boolean markRequested(AbnormalCancel cancel, OffsetDateTime requestedAt) {
        return Boolean.TRUE.equals(transaction.execute(status ->
                cancels.markCancelRequested(cancel, requestedAt, requestedAt.plus(CheckInterval.SETTLED)) == 1));
    }
}
