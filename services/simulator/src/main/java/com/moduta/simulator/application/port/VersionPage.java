package com.moduta.simulator.application.port;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 원본의 번호와 버전 한 쪽.
 *
 * @param versions 번호별 버전
 * @param nextCursor 다음 쪽. 끝이면 null
 */
public record VersionPage(
        Map<String, Long> versions, @Nullable String nextCursor) {

    /** 한 번에 물을 상세의 수. 두 서비스 모두 500건까지 받지만, bike는 번호를 주소에 넣어 보내 길이가 헤더 한도(8KB)에 가까워지므로 줄인다. */
    public static final int SNAPSHOT_COUNT = 200;
}
