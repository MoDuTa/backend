package com.moduta.rental.regional.domain.rental;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

/** 조회 기간. 두 날짜를 모두 포함하고 한국 날짜로 센다. */
public record DatePeriod(LocalDate from, LocalDate to) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int MAX_YEAR = 9999;
    private static final LocalDate FIRST_DAY = LocalDate.of(1, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(MAX_YEAR, 12, 31);

    /** 끝을 보내지 않으면 오늘까지, 시작을 보내지 않으면 끝에서 {@code defaultLength}를 거꾸로 센 날부터다. */
    public static DatePeriod of(
            @Nullable LocalDate from, @Nullable LocalDate to, LocalDate today, Period defaultLength) {
        LocalDate end = to == null ? today : to;
        return new DatePeriod(from == null ? end.minus(defaultLength) : from, end);
    }

    /** 기본 기간이 없는 조회. 보내지 않은 쪽은 제한하지 않는다. */
    public static DatePeriod ofOpen(@Nullable LocalDate from, @Nullable LocalDate to) {
        return new DatePeriod(from == null ? FIRST_DAY : from, to == null ? LAST_DAY : to);
    }

    /** 앞뒤가 바뀌지 않았고 연도가 네 자리인지 */
    public boolean isValid() {
        return !to.isBefore(from) && from.getYear() > 0 && to.getYear() <= MAX_YEAR;
    }

    public OffsetDateTime startsAt() {
        return from.atStartOfDay(KOREA).toOffsetDateTime();
    }

    public OffsetDateTime endsBefore() {
        return to.plusDays(1).atStartOfDay(KOREA).toOffsetDateTime();
    }
}
