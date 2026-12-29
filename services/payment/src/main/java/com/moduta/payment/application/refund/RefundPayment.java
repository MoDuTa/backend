package com.moduta.payment.application.refund;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import com.moduta.payment.application.refund.mapper.RefundResultMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundRepository;
import com.moduta.payment.domain.refund.RefundSplit;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-PAY-06 결제 환불의 접수. 환불 금액을 카드와 마일리지로 나눠 항목 잔액에서 예약하고 바로 답한다. 카드 취소는 커밋한 뒤 {@link
 * RequestRefundCancel}이 한다.
 *
 * <p>항목을 잠그지 않고 읽은 누계를 조건으로 갱신한다. 같은 항목의 환불이 겹치면 한쪽만 예약하고, 다른 쪽은 바뀐 잔액으로 처음부터 다시 한다(ERD
 * 3.2).
 */
@Service
@RequiredArgsConstructor
public class RefundPayment {

    /** 한 번 밀릴 때마다 다른 환불 하나가 처리된 것이라, 같은 항목에 이만큼 몰리는 일은 정상이면 없다. */
    private static final int MAX_ATTEMPTS = 10;

    private final PaymentRepository payments;
    private final PaymentItemRepository items;
    private final RefundRepository refunds;
    private final RefundStatusRecorder recorder;
    private final RefundResultMapper mapper;
    private final BusinessNumbers numbers;
    private final DatabaseNow now;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    /** billing은 응답을 잃으면 같은 환불 사유 번호로 다시 부른다. 그때는 저장한 배분과 지금 상태를 답한다. */
    public RefundPaymentResult execute(RefundPaymentCommand command) {
        LogContext.businessId(command.getRefundReasonId());
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Optional<RefundPaymentResult> result = transaction.execute(status -> accept(command, status));
            if (result.isPresent()) {
                return result.get();
            }
        }
        throw new IllegalStateException("같은 항목의 환불이 계속 겹쳐 접수하지 못했습니다: " + command.getPaymentItemId());
    }

    /** 다른 요청과 겹쳐 처음부터 다시 해야 하면 비어 있다. */
    private Optional<RefundPaymentResult> accept(RefundPaymentCommand command, TransactionStatus status) {
        Optional<Refund> existing = refunds.findByRefundReasonId(command.getRefundReasonId());
        if (existing.isPresent()) {
            return Optional.of(answerExisting(existing.get(), command));
        }
        Payment payment = payments.findByPaymentId(command.getPaymentId())
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
        PaymentItem item = items.findByPaymentItemIdAndPaymentIdAndTenantId(
                        command.getPaymentItemId(), payment.getPaymentId(), payment.getTenantId())
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAY_PAYMENT_ITEM_NOT_FOUND));
        if (payment.getStatus() != PaymentStatus.SUCCEEDED) {
            throw new BusinessException(PaymentErrorCode.PAY_PAYMENT_NOT_SUCCEEDED);
        }
        if (command.getAmount() > item.getRefundableAmount()) {
            throw new BusinessException(PaymentErrorCode.PAY_REFUND_EXCEEDS_BALANCE);
        }
        RefundSplit split = RefundSplit.of(item, command.getAmount());
        if (items.reserveRefund(item, split.cardCancelAmount(), split.mileageRestoreAmount()) == 0) {
            return Optional.empty();
        }
        OffsetDateTime acceptedAt = now.get();
        Refund refund = Refund.accept(numbers.next(), command.getRefundReasonId(), payment, item, split, acceptedAt);
        if (refunds.insertIfAbsent(refund) == 0) {
            // 같은 환불 사유 번호가 먼저 저장됐다. 방금 한 예약까지 되돌린다
            status.setRollbackOnly();
            return Optional.empty();
        }
        recorder.record(refund, null, ActorType.BILLING, acceptedAt);
        if (refund.isProcessing()) {
            events.publishEvent(new RequestRefundCancel.Requested(refund.getRefundId()));
        }
        return Optional.of(RefundPaymentResult.created(mapper.toResult(refund)));
    }

    private RefundPaymentResult answerExisting(Refund refund, RefundPaymentCommand command) {
        if (!refund.isSameRequest(command.getPaymentId(), command.getPaymentItemId(), command.getAmount())) {
            throw new BusinessException(PaymentErrorCode.PAY_REFUND_REASON_CONFLICT);
        }
        return RefundPaymentResult.existing(mapper.toResult(refund));
    }
}
