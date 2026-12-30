package com.moduta.rental.regional.domain.rental;

import java.time.LocalDate;

/** 그 날(한국) 시작해 끝난 유효 대여 수 */
public record DailyCount(LocalDate date, int endedCount) {}
