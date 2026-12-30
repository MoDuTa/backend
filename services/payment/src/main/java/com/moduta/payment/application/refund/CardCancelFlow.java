package com.moduta.payment.application.refund;

import com.moduta.payment.application.DatabaseNow;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.check.CheckInterval;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 카드 취소를 요청하고 확인하는 순서(F-PAY-07 3·4단계). 환불과 이상 취소가 같은 순서를 쓴다. 트랜잭션 밖에서 부른다. */
@Component
@RequiredArgsConstructor
class CardCancelFlow {

    private final SimulatorPort simulator;
    private final DatabaseNow now;

    /**
     * 아직 요청하지 않았으면 요청하고, 요청했으면 조회한다. 취소 기록이 없으면 같은 번호로 다시 요청한다.
     *
     * @return 다른 쪽이 이 취소를 요청하고 있으면 비어 있다
     */
    Optional<CardCancelResult> check(CardCancel cancel, Predicate<OffsetDateTime> markRequested) {
        @Nullable OffsetDateTime requestedAt = cancel.requestedAt();
        if (requestedAt != null) {
            OffsetDateTime checkedAt = now.get();
            CardCancelResult found = simulator.findCancel(cancel.cancelId());
            if (found.outcome() != CardCancelResult.Outcome.NOT_FOUND) {
                return Optional.of(found);
            }
            if (checkedAt.isBefore(requestedAt.plus(CheckInterval.SETTLED))) {
                // 요청이 아직 처리되는 중일 수 있다(R-PAY-03)
                return Optional.of(CardCancelResult.UNKNOWN);
            }
        }
        return request(cancel, markRequested);
    }

    /**
     * 취소를 요청한다고 저장한 다음에 요청한다. 그래야 요청하다 멈춰도 요청한 적이 있는 것으로 보고 조회부터 한다.
     *
     * @param markRequested 이 시각에 요청한다고 저장하는 일. 다른 쪽이 먼저 요청했으면 false
     */
    Optional<CardCancelResult> request(CardCancel cancel, Predicate<OffsetDateTime> markRequested) {
        if (!markRequested.test(now.get())) {
            return Optional.empty();
        }
        return Optional.of(simulator.requestCancel(cancel.cancelId(), cancel.paymentId(), cancel.amount()));
    }

    /**
     * 취소할 카드 승인.
     *
     * @param cancelId 멱등 키
     * @param requestedAt 마지막으로 요청한 시각. 아직 요청하지 않았으면 null
     */
    record CardCancel(
            String cancelId,
            String paymentId,
            int amount,
            @Nullable OffsetDateTime requestedAt) {}
}
