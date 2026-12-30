package com.moduta.rental.central.application.history.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 이용 내역 목록의 한 쪽 */
public record ListMyRidesResult(
        List<MyRideResult> items, @Nullable String nextCursor, int size) {}
