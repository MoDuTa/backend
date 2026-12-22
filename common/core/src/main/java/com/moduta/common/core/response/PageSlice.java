package com.moduta.common.core.response;

import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * 커서 방식으로 읽은 한 쪽. 쪽 크기보다 한 줄 더 읽어 다음 쪽이 있는지 가린다.
 *
 * @param items 이번 쪽의 줄
 * @param nextKey 다음 쪽을 시작할 정렬 키. 이번 쪽 마지막 줄의 키이고, 마지막 쪽이면 null
 * @param size 적용한 쪽 크기
 */
public record PageSlice<T, K>(List<T> items, @Nullable K nextKey, int size) {

    /**
     * {@code LIMIT size + 1}로 읽은 줄에서 한 쪽을 만든다.
     *
     * @param rows 읽은 줄
     */
    public static <T, K> PageSlice<T, K> of(List<T> rows, int size, Function<T, K> key) {
        if (rows.size() <= size) {
            return new PageSlice<>(List.copyOf(rows), null, size);
        }
        List<T> items = List.copyOf(rows.subList(0, size));
        return new PageSlice<>(items, key.apply(items.getLast()), size);
    }

    public <R> PageSlice<R, K> map(Function<T, R> mapper) {
        return new PageSlice<>(items.stream().map(mapper).toList(), nextKey, size);
    }
}
