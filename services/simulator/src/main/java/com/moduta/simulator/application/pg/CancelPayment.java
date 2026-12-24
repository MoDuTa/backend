package com.moduta.simulator.application.pg;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.application.pg.dto.CancelPaymentCommand;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import com.moduta.simulator.application.pg.mapper.MockTradeResultMapper;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.anomaly.AnomalySettingRepository;
import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.pg.CancelDeclineReason;
import com.moduta.simulator.domain.pg.MockCancel;
import com.moduta.simulator.domain.pg.MockCancelRepository;
import com.moduta.simulator.domain.pg.MockPayment;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-12 결제 승인·취소 응답(취소). 승인액 안에서 부분·전체 취소를 기록하고 답한다.
 *
 * <p>같은 환불 번호가 동시에 오면 늦은 쪽은 이미 늘린 취소 누계를 되돌린 뒤 처음 결과를 답해야 한다. 되돌리기와 다시 읽기가 한 트랜잭션에 들어갈 수 없어
 * {@code @Transactional} 대신 {@link TransactionTemplate}으로 나눈다.
 */
@Service
@RequiredArgsConstructor
public class CancelPayment {

    private final MockPaymentRepository payments;
    private final MockCancelRepository cancels;
    private final AnomalySettingRepository anomalies;
    private final MockTradeResultMapper mapper;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    /**
     * 취소하고 답한다.
     *
     * @return 답할 결과. 비어 있으면 payment에 답하지 않는다
     */
    public Optional<CancelPaymentResult> execute(CancelPaymentCommand command) {
        LogContext.businessId(command.getRefundId());
        try {
            return transaction.execute(status -> cancelAndAnswer(command));
        } catch (AlreadyRecordedException e) {
            // 다른 요청이 커밋한 뒤이므로 다시 하면 처음 기록을 찾는다
            return transaction.execute(status -> cancelAndAnswer(command));
        }
    }

    private Optional<CancelPaymentResult> cancelAndAnswer(CancelPaymentCommand command) {
        Set<AnomalyType> turnedOn = anomalies.findPgAnomalies();
        if (turnedOn.contains(AnomalyType.ALL_NO_RESPONSE)) {
            return Optional.empty();
        }
        Optional<MockCancel> recorded = cancels.findById(command.getRefundId());
        // 처음 기록을 찾은 뒤에 읽는다. 먼저 읽으면 그 사이에 다른 pod가 취소한 늦은 승인을 아직 보이지 않는다고 볼 수 있다.
        // DB가 마이크로초까지 저장한다. 처음 답과 다시 온 요청의 답이 같도록 먼저 자른다
        OffsetDateTime now = databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        if (recorded.isPresent()) {
            if (!recorded.get().hasSameRequest(command.getPaymentId(), command.getCancelAmount())) {
                throw new BusinessException(SimulatorErrorCode.SIM_CANCEL_MISMATCH);
            }
            return answer(recorded.get(), now);
        }
        MockCancel cancel = MockCancel.create(
                command.getRefundId(),
                command.getPaymentId(),
                command.getCancelAmount(),
                turnedOn.contains(AnomalyType.CANCEL_DECLINE) ? CancelDeclineReason.ANOMALY : cancel(command, now),
                !turnedOn.contains(AnomalyType.CANCEL_NO_RESPONSE),
                now);
        if (cancels.insertIfAbsent(cancel) == 0) {
            throw new AlreadyRecordedException();
        }
        return answer(cancel, now);
    }

    /** 취소 누계를 늘린다. 두 pod가 서로 다른 환불을 함께 처리해도 누계는 승인액을 넘지 않는다. */
    private @Nullable CancelDeclineReason cancel(CancelPaymentCommand command, OffsetDateTime now) {
        if (payments.addCanceledTotalIfCancelable(command.getPaymentId(), command.getCancelAmount(), now) == 1) {
            return null;
        }
        return findVisible(command.getPaymentId(), now)
                .filter(payment -> payment.isOverAmount(command.getCancelAmount()))
                .map(payment -> CancelDeclineReason.OVER_AMOUNT)
                .orElse(CancelDeclineReason.NOT_APPROVED);
    }

    /** 결과는 처음 기록대로, 취소 누계는 지금 값으로 답한다. */
    private Optional<CancelPaymentResult> answer(MockCancel cancel, OffsetDateTime now) {
        if (!cancel.isResponded()) {
            return Optional.empty();
        }
        @Nullable
        Integer canceledTotal = findVisible(cancel.getPaymentId(), now)
                .map(MockPayment::getCanceledTotal)
                .orElse(null);
        return Optional.of(mapper.toCancellation(cancel, canceledTotal));
    }

    private Optional<MockPayment> findVisible(String paymentId, OffsetDateTime now) {
        return payments.findById(paymentId).filter(payment -> payment.isVisibleAt(now));
    }

    /** 같은 환불 번호를 다른 요청이 먼저 기록했다. 이 요청이 늘린 취소 누계를 되돌리려고 던진다. */
    private static final class AlreadyRecordedException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
