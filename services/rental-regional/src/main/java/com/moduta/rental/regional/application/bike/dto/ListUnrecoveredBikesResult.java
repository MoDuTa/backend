package com.moduta.rental.regional.application.bike.dto;

import com.moduta.rental.regional.domain.bike.UnrecoveredBike;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 도난·분실 목록의 한 쪽 */
public record ListUnrecoveredBikesResult(
        List<UnrecoveredBike> items, @Nullable String nextCursor, int size) {}
