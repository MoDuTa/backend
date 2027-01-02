package com.moduta.settlement.domain.anomaly;

import java.time.OffsetDateTime;

/** 이상 건 목록에서 한 쪽이 끝난 자리. 함께 격리한 건이 있어 순번까지 비교한다. */
public record AnomalyPosition(OffsetDateTime firstSeenAt, long anomalyId) {

    /** 커서는 서명하지 않아 값이 빠진 채로 올 수 있다. 여기서 막으면 커서를 푸는 쪽이 잘못된 커서로 거절한다. */
    public AnomalyPosition {
        if (firstSeenAt == null) {
            throw new IllegalArgumentException("목록에서 이어 받을 자리에 시각이 없습니다");
        }
    }
}
