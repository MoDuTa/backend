package com.moduta.rental.regional.application.port;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 원본의 번호와 버전 한 쪽.
 *
 * @param versions 번호별 버전
 * @param nextCursor 다음 쪽. 끝이면 null
 * @param rejectedCount 값이 계약과 달라 뺀 건수
 */
public record VersionPage(
        Map<String, Long> versions, @Nullable String nextCursor, int rejectedCount) {}
