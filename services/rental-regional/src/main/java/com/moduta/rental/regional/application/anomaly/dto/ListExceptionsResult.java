package com.moduta.rental.regional.application.anomaly.dto;

import com.moduta.rental.regional.domain.anomaly.ExceptionItem;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 관리자 예외 목록의 한 쪽 */
public record ListExceptionsResult(
        List<ExceptionItem> items, @Nullable String nextCursor, int size) {}
