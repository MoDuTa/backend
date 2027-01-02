package com.moduta.prediction.domain.usage;

import java.util.List;

/**
 * 대여소 하나의 최근 이용 건수.
 *
 * @param rents 직전 10분·30분·60분의 누적 대여 건수
 * @param returns 직전 10분·30분·60분의 누적 반납 건수
 */
public record UsageCounts(String stationId, List<Integer> rents, List<Integer> returns) {}
