package com.moduta.rental.central.application.history.dto;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 이용 내역 목록의 조건. 날짜는 종료 날짜(한국)다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListMyRidesCommand {
    private final String userId;
    private final @Nullable LocalDate from;
    private final @Nullable LocalDate to;
    private final @Nullable String cursor;
    private final int size;
}
