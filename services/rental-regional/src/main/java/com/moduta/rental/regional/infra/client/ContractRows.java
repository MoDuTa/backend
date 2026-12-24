package com.moduta.rental.regional.infra.client;

import java.util.List;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/** 원본이 준 목록에서 값이 계약과 다른 줄만 빼고 읽는다. 한 줄 때문에 나머지 사본까지 맞추지 못하는 것을 막는다(F-RNT-26 E3). */
@Slf4j
public final class ContractRows {

    private ContractRows() {}

    /**
     * 한 줄씩 읽는다.
     *
     * @param read 한 줄을 읽는다. 계약과 다르면 {@link IllegalArgumentException}을 던진다
     * @return 뺀 줄의 수
     */
    public static <R> int read(List<? extends @Nullable R> rows, Consumer<R> read) {
        int rejectedCount = 0;
        for (@Nullable R row : rows) {
            try {
                if (row == null) {
                    throw new IllegalArgumentException("빈 줄이 왔습니다");
                }
                read.accept(row);
            } catch (IllegalArgumentException e) {
                log.warn("원본이 준 값이 계약과 달라 그 줄만 뺍니다: {}", e.getMessage());
                rejectedCount++;
            }
        }
        return rejectedCount;
    }
}
