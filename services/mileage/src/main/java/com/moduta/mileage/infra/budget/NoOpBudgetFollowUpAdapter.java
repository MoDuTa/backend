package com.moduta.mileage.infra.budget;

import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** WBS 2.5.3.2(F-MIL-05·06) 구현 전 기본 no-op 후속 처리 어댑터. */
@Component
class NoOpBudgetFollowUpAdapter implements StationTargetRejudgePort, WaitingEarnProcessorPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpBudgetFollowUpAdapter.class);

    @Override
    public void stopTargetsOnBudgetExhausted(String tenantId, LocalDate targetMonth, int exhaustSeq) {
        log.debug("F-MIL-05 소진 중단 대상 일괄 변경 대기 tenantId={} month={} exhaustSeq={}", tenantId, targetMonth, exhaustSeq);
    }

    @Override
    public void rejudgeTargetsOnBudgetResumed(String tenantId, LocalDate targetMonth) {
        log.debug("F-MIL-05 예산 재개/배정 대상 재판정 대기 tenantId={} month={}", tenantId, targetMonth);
    }

    @Override
    public void processWaitingEarns(String tenantId, LocalDate targetMonth) {
        log.debug("F-MIL-06 자동 배정 후 적립 대기 처리 대기 tenantId={} month={}", tenantId, targetMonth);
    }
}
