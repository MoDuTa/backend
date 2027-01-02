package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.saturation.SaturationLevel;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 시민 지도의 포화도 단계
 *
 * @param baseAt 재고 기준이나 트럭 목표를 마지막으로 저장한 회차. 저장한 적이 없으면 null
 */
public record GetSaturationLevelsResult(@Nullable OffsetDateTime baseAt, List<Station> stations) {

    /** 대여소 하나의 단계. 예측 대상 대여소가 아니면 {@code saturationLevel}이 null이다 */
    public record Station(String stationId, @Nullable SaturationLevel saturationLevel) {}
}
