package com.moduta.settlement.domain.monthly;

import com.moduta.common.core.error.BusinessException;
import com.moduta.settlement.domain.SettlementErrorCode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;

/**
 * 조회할 정산월의 범위. 두 달을 모두 포함한다.
 *
 * @param from 시작 정산월의 1일
 * @param to 종료 정산월의 1일
 */
public record MonthRange(LocalDate from, LocalDate to) {

    /** 두 달을 포함한 최대 개월 수(기능명세서 F-SET-01 입력) */
    private static final int MAX_MONTHS = 12;

    /** 형식이 틀리거나 시작이 늦거나 12개월을 넘으면 거절한다. */
    public static MonthRange of(String from, String to) {
        LocalDate first = parse(from);
        LocalDate last = parse(to);
        if (first.isAfter(last) || !last.isBefore(first.plusMonths(MAX_MONTHS))) {
            throw new BusinessException(SettlementErrorCode.SET_INVALID_MONTH_RANGE);
        }
        return new MonthRange(first, last);
    }

    /** 범위 안의 모든 달. 이른 달부터다. */
    public List<LocalDate> months() {
        return Stream.iterate(from, month -> !month.isAfter(to), month -> month.plusMonths(1))
                .toList();
    }

    /** ISO 형식은 다섯 자리 연도도 받으므로 자릿수를 먼저 확인한다. */
    private static LocalDate parse(String month) {
        if (!month.matches("\\d{4}-\\d{2}")) {
            throw new BusinessException(SettlementErrorCode.SET_INVALID_MONTH_RANGE);
        }
        try {
            return YearMonth.parse(month).atDay(1);
        } catch (DateTimeException e) {
            throw new BusinessException(SettlementErrorCode.SET_INVALID_MONTH_RANGE);
        }
    }
}
