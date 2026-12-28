package com.moduta.mileage.application.port;

import java.time.LocalDate;

/**
 * F-MIL-10 월 예산 자동 배정 저장 또는 F-MIL-05 지자체 이력 복구 후 해당 지자체의 적립 대기 건(F-MIL-06 E3·E4)을 처리하는 경계 포트.
 */
public interface WaitingEarnProcessorPort {

    void processWaitingEarns(String tenantId, LocalDate targetMonth);

    void processWaitingHistory(String tenantId);
}
