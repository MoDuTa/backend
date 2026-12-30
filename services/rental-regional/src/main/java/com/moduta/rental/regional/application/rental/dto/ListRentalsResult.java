package com.moduta.rental.regional.application.rental.dto;

import com.moduta.rental.regional.domain.rental.RentalRecord;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 대여·반납 내역 목록의 한 쪽 */
public record ListRentalsResult(
        List<RentalRecord> items, @Nullable String nextCursor, int size) {}
