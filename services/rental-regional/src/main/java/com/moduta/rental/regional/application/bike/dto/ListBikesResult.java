package com.moduta.rental.regional.application.bike.dto;

import com.moduta.rental.regional.domain.bike.BikeRecord;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 자전거 목록의 한 쪽 */
public record ListBikesResult(
        List<BikeRecord> items, @Nullable String nextCursor, int size) {}
