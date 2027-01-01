package com.moduta.prediction.domain.ops;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 이번 회차에 쓸 운행 현황.
 *
 * @param receivedAt 응답을 받은 시각. 받지 못했으면 null
 * @param centers 유효 시간 안의 현황. 센터 번호로 찾는다
 * @param staleCenterIds 받았지만 유효 시간 밖인 센터
 */
public record ReceivedOps(
        @Nullable OffsetDateTime receivedAt, Map<String, OpsCenter> centers, Set<String> staleCenterIds) {

    public static ReceivedOps none() {
        return new ReceivedOps(null, Map.of(), Set.of());
    }
}
