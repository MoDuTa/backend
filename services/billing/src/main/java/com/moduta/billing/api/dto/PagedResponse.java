package com.moduta.billing.api.dto;

import com.moduta.common.core.response.PageResponse;
import org.jspecify.annotations.Nullable;

/**
 * 합계와 목록을 함께 주는 성공 응답 {@code {"data": {...}, "page": {"nextCursor": null, "size": 20}}}. 목록만 주는 응답은 {@link PageResponse}를 쓴다.
 */
public record PagedResponse<T>(T data, PageResponse.Page page) {

    public static <T> PagedResponse<T> of(T data, @Nullable String nextCursor, int size) {
        return new PagedResponse<>(data, new PageResponse.Page(nextCursor, size));
    }
}
