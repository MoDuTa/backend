package com.moduta.station.application.map.dto;

import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-01 시민 지도에서 대여소 찾기. 남서·북동 경계를 포함한다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetStationMapCommand {
    private final BigDecimal south;
    private final BigDecimal west;
    private final BigDecimal north;
    private final BigDecimal east;
}
