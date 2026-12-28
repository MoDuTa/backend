package com.moduta.mileage.application.port;

import java.time.LocalDate;

/**
 * F-MIL-10 월 예산 자동 배정 저장 후 해당 지자체의 적립 대기 건(F-MIL-06)을 처리하는 경계 포트.
 *
 * <p>실제 적립 대기 처리 구현은 WBS 2.5.3.2(F-MIL-06)에서 연결한다.
 */
public interface WaitingEarnProcessorPort {

    void processWaitingEarns(String tenantId, LocalDate targetMonth);
}
