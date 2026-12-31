package com.moduta.settlement.domain.monthly;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 정산월. 수납은 결제 종료 시각, 환불은 환불 완료 시각이 속한 한국 시간의 달이고 그달 1일로 저장한다(D-SET-01). */
public final class SettlementMonth {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private SettlementMonth() {}

    public static LocalDate of(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toLocalDate().withDayOfMonth(1);
    }
}
