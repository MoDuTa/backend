package com.moduta.prediction.domain.forecast;

import com.moduta.prediction.domain.export.CsvLine;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 예측 오차 자료의 한 줄. 예측값 하나에 실제 값을 이은 것이다(API 명세서 3.4).
 *
 * @param actualRent 오차를 남기지 못했으면 null이고, 실제 값과 아래 둘이 모두 null이다
 * @param actualStock 오차를 남겼어도 구간 끝의 재고 기록이 없으면 null
 */
public record ForecastErrorRow(
        String stationId,
        OffsetDateTime baseAt,
        int horizonMin,
        String modelVersion,
        BigDecimal expectedRent,
        BigDecimal expectedReturn,
        BigDecimal expectedStock,
        @Nullable Integer actualRent,
        @Nullable Integer actualReturn,
        @Nullable Integer actualStock,
        @Nullable Integer truckNetChange,
        @Nullable Boolean isMileageOn) {

    /** 이름과 순서는 AI팀이 요청한 그대로다. */
    public static final String HEADER = "tenantId,stationId,baseTime,horizonMinutes,forecastVersion,"
            + "predictedRental,actualRental,predictedReturn,actualReturn,predictedInventory,actualInventory,"
            + "truckNetChange,mileageApplied,actualAvailable";

    public String toCsv(String tenantId) {
        return CsvLine.of(
                tenantId,
                stationId,
                baseAt,
                horizonMin,
                modelVersion,
                expectedRent.stripTrailingZeros(),
                actualRent,
                expectedReturn.stripTrailingZeros(),
                actualReturn,
                expectedStock.stripTrailingZeros(),
                actualStock,
                truckNetChange,
                isMileageOn,
                actualRent != null);
    }
}
