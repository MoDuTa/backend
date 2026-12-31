package com.moduta.settlement.application.closing;

import java.time.LocalDate;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 이번 회차에 비교할 지자체·정산월 하나. 답을 받지 못해 여러 번 비교해도 그날의 기록에 모두 세도록 횟수와 채운 건수를 모은다. */
@Getter
@RequiredArgsConstructor
class ClosingTarget {

    private final String tenantId;
    private final LocalDate month;

    /** 이번 회차가 도는 날(한국 시간) */
    private final LocalDate runDate;

    private int compareCount;
    private int filledCollectCount;
    private int filledRefundCount;

    /** payment에 물어본 횟수를 더한다. 답을 받지 못한 것도 센다. */
    void addComparisons(int count) {
        compareCount += count;
    }

    void addFilledCollections(int count) {
        filledCollectCount += count;
    }

    void addFilledRefunds(int count) {
        filledRefundCount += count;
    }
}
