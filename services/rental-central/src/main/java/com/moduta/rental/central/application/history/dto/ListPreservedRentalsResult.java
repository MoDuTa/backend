package com.moduta.rental.central.application.history.dto;

import com.moduta.rental.central.domain.history.RideHistory;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 보존본 대여·반납 내역 목록의 한 쪽 */
public record ListPreservedRentalsResult(
        List<RideHistory> items, @Nullable String nextCursor, int size) {}
