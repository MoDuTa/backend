package com.moduta.payment.domain;

import com.moduta.common.core.error.BusinessException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 거래를 고르는 기간. 날짜와 월은 한국 시간의 자정에 바뀐다(D-PAY-03).
 *
 * @param from 시작 시각
 * @param until 끝 시각. 이 시각의 거래는 다음 기간에 든다
 */
public record QueryPeriod(OffsetDateTime from, OffsetDateTime until) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final int MAX_MONTHS = 12;
    private static final int DEFAULT_MONTHS = 3;

    /** 기간을 담은 커서는 서명하지 않아 시각이 빠진 채로 올 수 있다. */
    public QueryPeriod {
        Objects.requireNonNull(from);
        Objects.requireNonNull(until);
    }

    /** 시작일부터 종료일까지. 두 날을 모두 포함해 12개월을 넘으면 거절한다(F-PAY-04 입력). */
    public static QueryPeriod ofDates(String from, String to) {
        LocalDate first = parseDate(from);
        LocalDate last = parseDate(to);
        if (first.isAfter(last) || first.isBefore(last.minusMonths(MAX_MONTHS).plusDays(1))) {
            throw new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        }
        return between(first, last.plusDays(1));
    }

    /** 시민이 고른 기간. 시작일이 없으면 오늘에서 3개월 전, 종료일이 없으면 오늘이고 길이는 제한하지 않는다(F-PAY-03 입력). */
    public static QueryPeriod ofOptionalDates(@Nullable String from, @Nullable String to, OffsetDateTime now) {
        LocalDate today = now.atZoneSameInstant(KOREA).toLocalDate();
        LocalDate first = from == null ? today.minusMonths(DEFAULT_MONTHS) : parseDate(from);
        LocalDate last = to == null ? today : parseDate(to);
        if (first.isAfter(last)) {
            throw new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        }
        return between(first, last.plusDays(1));
    }

    public static QueryPeriod ofDate(String date) {
        LocalDate day = parseDate(date);
        return between(day, day.plusDays(1));
    }

    public static QueryPeriod ofMonth(String month) {
        LocalDate first = parseDate(month + "-01");
        return between(first, first.plusMonths(1));
    }

    /** ISO 형식은 다섯 자리 연도도 받으므로 자릿수를 먼저 확인한다. */
    private static LocalDate parseDate(String date) {
        if (!date.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeException e) {
            throw new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        }
    }

    private static QueryPeriod between(LocalDate first, LocalDate next) {
        return new QueryPeriod(
                first.atStartOfDay(KOREA).toOffsetDateTime(),
                next.atStartOfDay(KOREA).toOffsetDateTime());
    }
}
