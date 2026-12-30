package com.moduta.rental.central.domain.history;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;

/**
 * 시민에게 보여 주는 기준(D-RNT-197·213). 1년이 지난 대여는 요금이 1원 이상인 것만 5년까지 날짜, 시간, 금액으로 보여 준다.
 *
 * @param today 오늘(한국 날짜)
 * @param detailFrom 이때부터 끝난 대여는 상세까지 보여 준다. 오늘의 1년 전 날짜가 시작되는 시각이다
 * @param feeOnlyAfter 이때까지 끝난 대여는 보여 주지 않는다
 */
public record RideVisibility(LocalDate today, OffsetDateTime detailFrom, OffsetDateTime feeOnlyAfter) {

    /**
     * 지금을 기준으로 정한다.
     *
     * @param now 한국 시간대의 지금
     */
    public static RideVisibility at(ZonedDateTime now) {
        LocalDate today = now.toLocalDate();
        return new RideVisibility(
                today,
                today.minusYears(1).atStartOfDay(now.getZone()).toOffsetDateTime(),
                now.minusYears(5).toOffsetDateTime());
    }

    public boolean hasDetail(OffsetDateTime endedAt) {
        return !endedAt.isBefore(detailFrom);
    }
}
