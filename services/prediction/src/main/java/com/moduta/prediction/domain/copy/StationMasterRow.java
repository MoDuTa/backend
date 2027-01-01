package com.moduta.prediction.domain.copy;

import com.moduta.prediction.domain.export.CsvLine;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 대여소 기준정보 파일의 한 줄(API 명세서 3.4) */
public record StationMasterRow(
        String stationId,
        @Nullable String stationName,
        BigDecimal latitude,
        BigDecimal longitude,
        int rackCount,
        boolean isOperating,
        OffsetDateTime changedAt,
        @Nullable String centerId,
        @Nullable String stationNo) {

    public static final String HEADER =
            "stationId,stationName,latitude,longitude,capacity,operating,changedAt,centerId,stationNo";

    public String toCsv() {
        return CsvLine.of(
                stationId, stationName, latitude, longitude, rackCount, isOperating, changedAt, centerId, stationNo);
    }
}
