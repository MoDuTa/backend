package com.moduta.rental.central.domain.history;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

/** 조회 기간. 두 날짜를 모두 포함하고 한국 날짜로 센다. */
public record DatePeriod(LocalDate from, LocalDate to) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int MAX_YEAR = 9999;

    /** 끝을 보내지 않으면 오늘까지, 시작을 보내지 않으면 끝에서 {@code defaultLength}를 거꾸로 센 날부터다(D-RNT-213). */
    public static DatePeriod of(
            @Nullable LocalDate from, @Nullable LocalDate to, LocalDate today, Period defaultLength) {
        LocalDate end = to == null ? today : to;
        return new DatePeriod(from == null ? end.minus(defaultLength) : from, end);
    }

    /** 앞뒤가 바뀌지 않았고 연도가 네 자리인지 */
    public boolean isValid() {
        return !to.isBefore(from) && from.getYear() > 0 && to.getYear() <= MAX_YEAR;
    }

    /** 끝 날짜에서 1년을 거꾸로 센 날보다 앞에서 시작하는지. 그날이 없으면 그달 말일로 본다(D-RNT-213). */
    public boolean isLongerThanYear() {
        return from.isBefore(to.minusYears(1));
    }

    public OffsetDateTime startsAt() {
        return from.atStartOfDay(KOREA).toOffsetDateTime();
    }

    public OffsetDateTime endsBefore() {
        return to.plusDays(1).atStartOfDay(KOREA).toOffsetDateTime();
    }
}
