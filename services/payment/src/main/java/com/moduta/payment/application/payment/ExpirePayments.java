package com.moduta.payment.application.payment;

import com.moduta.common.core.log.LogContext;
import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.check.CheckRounds;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-PAY-07 미결 결제·환불 확인의 1단계. 유효시간이 지난 결제 대기를 만료로 끝낸다. 결제마다 트랜잭션을 나눈다. */
@Service
@RequiredArgsConstructor
public class ExpirePayments {

    private final PaymentRepository payments;
    private final PaymentStatusRecorder recorder;
    private final CheckRounds rounds;
    private final DatabaseNow now;
    private final TransactionTemplate transaction;

    public void execute() {
        CheckRounds.Round round = rounds.start();
        OffsetDateTime expiredBy = round.startedAt().minus(Payment.EXPIRY_GRACE);
        // 만료하지 못한 결제는 결제 대기로 남는다. 이번 회차에서는 빼고 나머지를 이어 가며, 다음 회차에 다시 고른다
        List<String> failed = new ArrayList<>();
        List<Payment> expired;
        do {
            expired = payments.findExpired(expiredBy, failed.toArray(String[]::new), CheckRounds.LIMIT);
            round.run(expired, this::expire, payment -> failed.add(payment.getPaymentId()));
        } while (expired.size() == CheckRounds.LIMIT && !round.isOver());
    }

    private void expire(Payment payment) {
        LogContext.businessId(payment.getPaymentId());
        transaction.executeWithoutResult(status -> {
            OffsetDateTime closedAt = now.get();
            if (payments.expire(payment, closedAt) == 0) {
                return;
            }
            Payment closed = payments.findByPaymentIdAndTenantId(payment.getPaymentId(), payment.getTenantId())
                    .orElseThrow();
            recorder.record(closed, PaymentStatus.PENDING, ActorType.SYSTEM, closedAt);
        });
    }
}
