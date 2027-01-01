package com.moduta.rental.regional.domain.bike;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 여러 자전거의 LTE가 되풀이해 끊긴 대여소.
 *
 * @param bikeNos 그 대여소에서 LTE 반복 끊김이 된 서로 다른 자전거
 * @param lastRepeatedAt 그 가운데 가장 늦은 때
 */
public record LteShadow(String stationId, List<String> bikeNos, OffsetDateTime lastRepeatedAt) {}
