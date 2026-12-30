package com.moduta.rental.regional.application.rental.dto;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.RentalStatus;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여·반납 내역 목록의 조건. 날짜는 대여 시작 날짜(한국)다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListRentalsCommand {
    private final @Nullable LocalDate from;
    private final @Nullable LocalDate to;
    private final @Nullable String stationId;
    private final @Nullable EndReason endReason;
    private final @Nullable RentalStatus status;
    private final @Nullable UsageStatus usageStatus;
    private final @Nullable String cursor;
    private final int size;
}
