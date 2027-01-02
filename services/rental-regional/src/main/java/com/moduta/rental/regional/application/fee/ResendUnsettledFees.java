package com.moduta.rental.regional.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.port.FeeEventPort;
import com.moduta.rental.regional.application.schedule.StepFailures;
import com.moduta.rental.regional.domain.rental.DueFee;
import com.moduta.rental.regional.domain.rental.RentalFeeRepository;
import com.moduta.rental.regional.domain.rental.UnsettledFeeRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-22 요금 처리 결과 반영(E3 다시 보내기). billing의 처리 결과가 없는 가장 큰 차수의 요금 확정을 같은 내용으로 다시 보낸다.
 *
 * <p>다시 보낼 시각을 조건에 넣어 옮긴 pod만 보낸다. 대여마다 트랜잭션을 나눠 한 건이 실패해도 나머지는 보낸다.
 */
@Service
@RequiredArgsConstructor
public class ResendUnsettledFees {

    /** 한 회차(1분)에 보내는 수 */
    private static final int LIMIT = 500;

    private final UnsettledFeeRepository unsettledFees;
    private final RentalFeeRepository fees;
    private final FeeEventPort events;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        StepFailures failures = new StepFailures();
        for (DueFee due : unsettledFees.findDue(now, LIMIT)) {
            failures.run(
                    "요금 확정 다시 보내기 " + due.rentalId(),
                    () -> transaction.executeWithoutResult(status -> resend(due, now)));
        }
        failures.throwIfAny();
    }

    private void resend(DueFee due, OffsetDateTime now) {
        if (unsettledFees.moveResendIfUnchanged(due, due.nextAfter(now)) == 1) {
            events.publishConfirmed(fees.get(due.rentalId(), due.revision()));
        }
    }
}
