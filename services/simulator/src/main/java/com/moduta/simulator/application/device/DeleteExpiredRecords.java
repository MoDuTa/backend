package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.device.SessionRequestRepository;
import com.moduta.simulator.domain.device.UnlockAttemptRepository;
import com.moduta.simulator.domain.pg.MockCancelRepository;
import com.moduta.simulator.domain.pg.MockPaymentRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SIM-11 자산 사본 반영(5단계). 보존 기간이 지난 모의 거래, 조작 기록, 세션 키 요청 기록, 단말 난수와 해제 기록을 지운다(ERD 6장). 두 번
 * 지워도 결과가 같다.
 *
 * <p>승인된 결제와 그 취소 기록, 유효한 세션이 남은 요청 기록은 지우지 않는다. 세션의 만료와 난수를 낸 시각은 DB 시각이라 DB 시각으로 판정한다.
 */
@Service
@RequiredArgsConstructor
public class DeleteExpiredRecords {

    private static final int TRADE_DAYS = 90;
    private static final int ACTION_YEARS = 1;
    private static final int SESSION_REQUEST_DAYS = 1;
    private static final int UNLOCK_ATTEMPT_DAYS = 1;

    private final MockPaymentRepository payments;
    private final MockCancelRepository cancels;
    private final ConsoleActionRepository actions;
    private final SessionRequestRepository sessionRequests;
    private final UnlockAttemptRepository unlockAttempts;
    private final Clock clock;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        cancels.deleteWithoutApprovalBefore(now.minusDays(TRADE_DAYS));
        payments.deleteDeclinedBefore(now.minusDays(TRADE_DAYS));
        actions.deleteActedBefore(now.minusYears(ACTION_YEARS));
        OffsetDateTime databaseNow = databaseTime.now().atOffset(ZoneOffset.UTC);
        sessionRequests.deleteExecutedBefore(databaseNow.minusDays(SESSION_REQUEST_DAYS), databaseNow);
        unlockAttempts.deleteIssuedBefore(databaseNow.minusDays(UNLOCK_ATTEMPT_DAYS));
    }
}
