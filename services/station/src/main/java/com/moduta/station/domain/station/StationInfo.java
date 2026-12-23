package com.moduta.station.domain.station;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_AREA;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/** F-STN-02·03 대여소 등록과 정보 정정에 공통인 현장 정보. */
@Embeddable
public record StationInfo(
        String stationName,
        String address,
        @Column(precision = 10, scale = 7) BigDecimal latitude,
        @Column(precision = 10, scale = 7) BigDecimal longitude,
        String districtCode,
        String adminDongCode,
        int rackCount,
        @Nullable String operatingHours,
        @Nullable String closedDays) {
    public StationInfo {
        stationName = stationName.strip();
        if (stationName.isEmpty()
                || address.isBlank()
                || rackCount < 1
                || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0
                || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
        if (!districtCode.matches("[0-9]{5}") || !adminDongCode.matches("[0-9]{10}")) {
            throw new BusinessException(STN_INVALID_AREA);
        }
        latitude = latitude.setScale(7, RoundingMode.HALF_UP);
        longitude = longitude.setScale(7, RoundingMode.HALF_UP);
    }
}
