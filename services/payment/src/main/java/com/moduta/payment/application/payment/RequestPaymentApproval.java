package com.moduta.payment.application.payment;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.FailReason;
import com.moduta.payment.domain.payment.MileageSplit;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.payment.PendingReason;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-PAY-01 결제 승인 요청. 마일리지를 보류한 다음 카드 결제액을 승인하고 결제를 끝낸다.
 *
 * <p>요청 차수를 저장한 뒤 mileage를, 승인 중으로 바꾼 뒤 결제 시뮬레이터를 부른다. 부르는 동안에는 트랜잭션과 행 잠금을 쥐지 않고, 답을
 * 받으면 행을 다시 잠가 상태와 차수가 그대로인지 확인한다. 그래서 요청이 겹쳐도 카드 승인은 마지막 차수에서 한 번만 나간다.
 */
@Service
@RequiredArgsConstructor
public class RequestPaymentApproval {

    private final PaymentRepository payments;
    private final PaymentItemRepository items;
    private final PaymentStatusRecorder recorder;
    private final MileagePort mileage;
    private final SimulatorPort simulator;
    private final PaymentResultMapper mapper;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    public MyPaymentResult execute(RequestPaymentApprovalCommand command) {
        LogContext.businessId(command.getPaymentId());
        Step accepted = transaction.execute(status -> accept(command));
        if (!accepted.isContinued()) {
            return mapper.toMyResult(accepted.payment());
        }
        Payment request = accepted.payment();
        if (request.getMileageAmount() > 0) {
            MileageHoldResult hold = mileage.hold(
                    request.getPaymentId(),
                    request.getRequestSeq(),
                    request.getUserId(),
                    request.getTenantId(),
                    request.getMileageAmount());
            if (hold != MileageHoldResult.HELD) {
                return answerNotHeld(request, hold);
            }
        }
        Step started = transaction.execute(status -> startApproval(request));
        if (!started.isContinued()) {
            return mapper.toMyResult(started.payment());
        }
        CardApprovalResult approval = simulator.requestApproval(
                request.getPaymentId(), request.getCardAmount(), Objects.requireNonNull(request.getMockCard()));
        if (approval == CardApprovalResult.UNKNOWN) {
            // 승인 중으로 두면 F-PAY-07이 거래를 조회해 끝낸다(E5)
            return mapper.toMyResult(started.payment());
        }
        return mapper.toMyResult(transaction.execute(status -> applyApproval(request, approval)));
    }

    /** 2단계. 받을 수 있는 요청이면 차수를 올린다. 이미 승인 중이거나 끝난 결제는 그대로 둔다(A2). */
    private Step accept(RequestPaymentApprovalCommand command) {
        Payment payment = lock(command.getPaymentId(), command.getUserId());
        if (!payment.isPending()) {
            return new Step(false, payment);
        }
        if (payment.isExpiredAt(now())) {
            throw new BusinessException(PaymentErrorCode.PAY_PAYMENT_EXPIRED);
        }
        if (command.getMileageAmount() > payment.getAmount()) {
            throw new BusinessException(PaymentErrorCode.PAY_MILEAGE_EXCEEDS_AMOUNT);
        }
        if (command.getMileageAmount() < payment.getAmount() && command.getMockCard() == null) {
            throw new BusinessException(PaymentErrorCode.PAY_MOCK_CARD_REQUIRED);
        }
        payment.acceptApprovalRequest(command.getMileageAmount(), command.getMockCard());
        return new Step(true, payment);
    }

    /** 보류하지 못했으면 결제 대기로 남긴다(E2, E3). 그사이 끝났거나 나중 요청이 왔으면 사유 없이 지금 상태를 답한다. */
    private MyPaymentResult answerNotHeld(Payment request, MileageHoldResult hold) {
        Payment current = payments.findByPaymentIdAndUserId(request.getPaymentId(), request.getUserId())
                .orElseThrow();
        if (hold == MileageHoldResult.OUTDATED || !current.isPendingFor(request.getRequestSeq())) {
            return mapper.toMyResult(current);
        }
        return mapper.toMyResult(
                current,
                hold == MileageHoldResult.INSUFFICIENT
                        ? PendingReason.MILEAGE_INSUFFICIENT
                        : PendingReason.MILEAGE_UNAVAILABLE);
    }

    /** 4단계. 항목별로 나누고 승인 중으로 바꾼다. 카드 결제액이 없으면 여기서 성공으로 끝낸다(A1). */
    private Step startApproval(Payment request) {
        Payment payment = lock(request.getPaymentId(), request.getUserId());
        if (!payment.isPendingFor(request.getRequestSeq())) {
            return new Step(false, payment);
        }
        OffsetDateTime now = now();
        MileageSplit.apply(
                items.findByPaymentIdAndTenantIdOrderByItemSeq(payment.getPaymentId(), payment.getTenantId()),
                payment.getMileageAmount());
        boolean hasCardAmount = payment.getCardAmount() > 0;
        if (hasCardAmount) {
            payment.startApproving(now);
        } else {
            payment.succeed(now);
        }
        recorder.record(payment, PaymentStatus.PENDING, ActorType.CITIZEN, now);
        return new Step(hasCardAmount, payment);
    }

    /** 5단계와 E4. 답이 아주 늦어 F-PAY-07이 먼저 끝냈으면 그 결과를 그대로 답한다. */
    private Payment applyApproval(Payment request, CardApprovalResult approval) {
        Payment payment = lock(request.getPaymentId(), request.getUserId());
        if (payment.getStatus() != PaymentStatus.APPROVING) {
            return payment;
        }
        OffsetDateTime now = now();
        if (approval == CardApprovalResult.APPROVED) {
            payment.succeed(now);
        } else {
            payment.fail(FailReason.DECLINED, now);
        }
        recorder.record(payment, PaymentStatus.APPROVING, ActorType.SYSTEM, now);
        return payment;
    }

    private Payment lock(String paymentId, String userId) {
        return payments.findByPaymentIdAndUserIdForUpdate(paymentId, userId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
    }

    /** 잠금을 기다리는 동안 유효 시각이 지날 수 있어 잠근 다음에 읽는다. */
    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    /**
     * 한 트랜잭션이 끝난 뒤의 결제.
     *
     * @param isContinued 이 요청이 다음 단계로 가는지. 아니면 지금 상태를 답하고 끝낸다
     */
    private record Step(boolean isContinued, Payment payment) {}
}
