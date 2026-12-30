package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;

/** 이용 상태 변경 이력의 정렬 키 */
public record UsageHistoryKey(OffsetDateTime changedAt, long historyId) {}
