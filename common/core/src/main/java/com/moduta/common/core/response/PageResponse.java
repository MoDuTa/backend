package com.moduta.common.core.response;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 목록 성공 응답 {@code {"data": [], "page": {"nextCursor": null, "size": 20}}} */
public record PageResponse<T>(List<T> data, Page page) {

    /**
     * 쪽 정보.
     *
     * @param nextCursor 다음 쪽 커서. 마지막 쪽이면 null
     * @param size 적용한 쪽 크기
     */
    public record Page(@Nullable String nextCursor, int size) {}

    public static <T> PageResponse<T> of(List<T> data, @Nullable String nextCursor, int size) {
        return new PageResponse<>(List.copyOf(data), new Page(nextCursor, size));
    }
}
