package com.moduta.rental.regional.domain.outage;

import java.time.OffsetDateTime;

/**
 * 지자체 통신 장애 한 번.
 *
 * @param startedAt 그때 끊긴 자전거들의 마지막 수신 가운데 가장 늦은 시각. 알아챈 시각보다 앞선다(D-RNT-242)
 * @param lostBikeCount 시작 때 함께 끊긴 자전거 수
 */
public record CommOutage(long outageId, OffsetDateTime startedAt, int lostBikeCount) {}
