package com.moduta.prediction.domain.refresh;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 세 요청에 함께 넣는 대여소 하나의 입력(R-PRD-05).
 *
 * @param stockCount 입력을 모으는 시각 전의 마지막 재고. 재고 기록이 없으면 null이고 0으로 바꾸지 않는다
 * @param rents 직전 10분·30분·60분의 대여 건수. 셀 수 없는 구간은 null이다
 * @param returns 직전 10분·30분·60분의 반납 건수. 셀 수 없는 구간은 null이다
 */
public record StationInput(
        String stationId,
        String centerId,
        int rackCount,
        @Nullable Integer stockCount,
        List<@Nullable Integer> rents,
        List<@Nullable Integer> returns) {}
