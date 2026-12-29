package com.moduta.rental.regional.application.field.dto;

import com.moduta.rental.regional.domain.field.OutsideTarget;
import com.moduta.rental.regional.domain.field.StationAvailability;
import com.moduta.rental.regional.domain.field.StationTarget;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 같은 시점에 읽은 한 지자체의 현장 현황.
 *
 * @param baseAt 세 목록을 읽은 시각
 */
public record GetFieldStatusResult(
        OffsetDateTime baseAt,
        List<StationAvailability> stations,
        List<StationTarget> stationTargets,
        List<OutsideTarget> outsideTargets) {}
