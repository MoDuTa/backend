package com.moduta.prediction.domain.forecast;

import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.HorizonValue;
import com.moduta.prediction.domain.refresh.StationHold;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 수요 예측 응답의 값을 확인한다(F-PRD-05 5단계). 한 구간이라도 어긋나면 그 대여소의 예측값을 모두 버린다. */
public final class ForecastCheck {

    /** 회차마다 받는 구간(분) */
    public static final List<Integer> HORIZONS = List.of(30, 60, 120);

    /** 예측값 컬럼에 들어가지 않는 크기 */
    private static final BigDecimal TOO_LARGE = BigDecimal.valueOf(100_000_000);

    private ForecastCheck() {}

    public static CheckedAnswer<Forecast> check(AnswerRows<ForecastValue> answer) {
        List<Forecast> results = new ArrayList<>();
        List<StationHold> holds = new ArrayList<>();
        List<Omission> omissions = new ArrayList<>(answer.omissions());
        answer.rows().forEach((station, row) -> {
            if (!row.isAvailable()) {
                holds.add(StationHold.of(station.stationId(), row.reason()));
                return;
            }
            List<Forecast> forecasts = forecasts(row);
            if (forecasts.size() == HORIZONS.size()) {
                results.addAll(forecasts);
            } else {
                omissions.add(Omission.ofStation(OmissionReason.BAD_VALUE, station.centerId(), station.stationId()));
            }
        });
        return new CheckedAnswer<>(results, holds, omissions);
    }

    private static List<Forecast> forecasts(StationAnswer<ForecastValue> row) {
        return HORIZONS.stream()
                .map(horizon -> forecast(row, horizon))
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<Forecast> forecast(StationAnswer<ForecastValue> row, int horizon) {
        ForecastValue value = row.value();
        String policy = row.policy();
        String version = row.version();
        HorizonValue numbers = value == null ? null : value.horizons().get(horizon);
        if (policy == null || version == null || numbers == null) {
            return Optional.empty();
        }
        BigDecimal rent = numbers.rental();
        BigDecimal giveback = numbers.giveback();
        BigDecimal stock = numbers.inventory();
        if (rent == null || giveback == null || stock == null) {
            return Optional.empty();
        }
        if (rent.signum() < 0
                || giveback.signum() < 0
                || isTooLarge(rent)
                || isTooLarge(giveback)
                || isTooLarge(stock)) {
            return Optional.empty();
        }
        return Optional.of(new Forecast(row.stationId(), horizon, rent, giveback, stock, policy, version));
    }

    private static boolean isTooLarge(BigDecimal value) {
        return value.abs().compareTo(TOO_LARGE) >= 0;
    }
}
