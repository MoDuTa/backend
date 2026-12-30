package com.moduta.rental.regional.application.anomaly.dto;

import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import com.moduta.rental.regional.domain.anomaly.ExceptionKind;
import com.moduta.rental.regional.domain.anomaly.ExceptionStatus;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 관리자 예외 목록의 조건. 날짜는 생긴 날짜(한국)다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListExceptionsCommand {
    private final boolean isCentralMaster;
    private final @Nullable ExceptionKind kind;
    private final @Nullable AnomalyType anomalyType;
    private final ExceptionStatus status;
    private final @Nullable LocalDate from;
    private final @Nullable LocalDate to;
    private final @Nullable String cursor;
    private final int size;
}
