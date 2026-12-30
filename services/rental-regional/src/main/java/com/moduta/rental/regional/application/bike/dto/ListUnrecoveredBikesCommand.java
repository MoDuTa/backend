package com.moduta.rental.regional.application.bike.dto;

import com.moduta.rental.regional.domain.bike.UnrecoveredReason;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 도난·분실 목록의 조건. 날짜는 미회수가 된 날짜(한국)다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListUnrecoveredBikesCommand {
    private final @Nullable UnrecoveredReason unrecoveredReason;
    private final @Nullable Boolean isLongUnrecovered;
    private final @Nullable LocalDate from;
    private final @Nullable LocalDate to;
    private final @Nullable String cursor;
    private final int size;
}
