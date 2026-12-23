package com.moduta.rental.regional.application.port;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 원본의 번호와 버전 한 쪽.
 *
 * @param versions 번호별 버전
 * @param nextCursor 다음 쪽. 끝이면 null
 */
public record VersionPage(
        Map<String, Long> versions, @Nullable String nextCursor) {}
