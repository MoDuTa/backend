package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 다시 보내기 시작할 때가 지나도록 billing의 처리 결과가 없는 대여.
 *
 * @param pendingCount 대여 수
 * @param oldestConfirmedAt 그 가운데 가장 먼저 확정한 시각. 하나도 없으면 null
 */
public record FeeBacklog(int pendingCount, @Nullable OffsetDateTime oldestConfirmedAt) {

    private static final int FLOOD_LIMIT = 1_000;

    /** 대여마다 이상 건을 남기지 않고 ROOT 운영 알림만 보낼 만큼 밀렸는지(F-RNT-22 E3) */
    public boolean isFlooded() {
        return pendingCount > FLOOD_LIMIT;
    }
}
