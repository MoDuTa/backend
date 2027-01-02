package com.moduta.rental.regional.api.internal.dto;

import com.moduta.common.core.response.PageResponse;
import org.jspecify.annotations.Nullable;

/** 목록과 그 밖의 값을 함께 주는 응답 {@code {"data": {..., "items": []}, "page": {}}}. API-RNT-41·42가 쓴다. */
public record PagedDataResponse<T>(T data, PageResponse.Page page) {

    public static <T> PagedDataResponse<T> of(T data, @Nullable String nextCursor, int size) {
        return new PagedDataResponse<>(data, new PageResponse.Page(nextCursor, size));
    }
}
