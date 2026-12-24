package com.moduta.rental.regional.domain.copy;

import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * policy가 같은 시점에 읽어 준 정책 전체(API-POL-19).
 *
 * @param lastChangeNo 읽은 시점의 마지막 변경 순서
 * @param current 현재 버전. 없으면 null
 * @param planned 유효한 시행 예정 버전 전체
 */
public record PolicySnapshot(long lastChangeNo, @Nullable PolicyVersion current, List<PolicyVersion> planned) {

    public List<PolicyVersion> versions() {
        return Stream.concat(Stream.ofNullable(current), planned.stream()).toList();
    }
}
