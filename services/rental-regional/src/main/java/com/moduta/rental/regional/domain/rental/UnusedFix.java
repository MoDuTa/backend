package com.moduta.rental.regional.domain.rental;

import java.time.LocalDate;

/**
 * 이미 끝난 대여를 요금 없이 종료로 바꾼 건(F-RNT-07 A2-2).
 *
 * @param originalStartDate 원래 대여 시작일(한국)
 */
public record UnusedFix(String rentalId, LocalDate originalStartDate) {}
