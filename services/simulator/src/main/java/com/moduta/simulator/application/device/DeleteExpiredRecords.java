package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.pg.MockCancelRepository;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-11 자산 사본 반영(5단계). 보존 기간이 지난 모의 거래와 조작 기록을 지운다(ERD 6장). 두 번 지워도 결과가 같다. */
@Service
@RequiredArgsConstructor
public class DeleteExpiredRecords {

    private static final int TRADE_DAYS = 90;
    private static final int ACTION_YEARS = 1;

    private final MockPaymentRepository payments;
    private final MockCancelRepository cancels;
    private final ConsoleActionRepository actions;
    private final Clock clock;

    @Transactional
    public void execute() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        // 취소부터 지운다. 취소 기록이 남은 승인은 지우지 않는다
        cancels.deleteProcessedBefore(now.minusDays(TRADE_DAYS));
        payments.deleteFinishedBefore(now.minusDays(TRADE_DAYS));
        actions.deleteActedBefore(now.minusYears(ACTION_YEARS));
    }
}
