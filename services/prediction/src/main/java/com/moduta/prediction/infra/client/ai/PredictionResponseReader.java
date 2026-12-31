package com.moduta.prediction.infra.client.ai;

import com.moduta.prediction.application.port.PredictionRequest;
import com.moduta.prediction.domain.forecast.ForecastCheck;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.HorizonValue;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationAnswer.PlanAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.Horizon;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.Mileage;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.Result;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.Station;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.Truck;
import com.moduta.prediction.infra.client.ai.dto.PredictionClientResponse.TruckPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * AI 응답의 형식을 확인하고 옮긴다. 형식이 어긋나면 {@link IllegalArgumentException}을 던지고 응답 전체를 쓰지 않는다. 값이 규칙에 맞는지는 저장하기 전에
 * 대여소마다 따로 본다.
 */
final class PredictionResponseReader {

    private static final int MAX_ID_LENGTH = 40;

    private PredictionResponseReader() {}

    static List<StationAnswer<ForecastValue>> forecasts(
            String tenantId, PredictionRequest request, PredictionClientResponse response) {
        return read(tenantId, request, null, response, Station::getForecast, PredictionResponseReader::forecast);
    }

    static List<StationAnswer<MileageValue>> mileages(
            String tenantId, PredictionRequest request, PredictionClientResponse response) {
        return read(tenantId, request, null, response, Station::getMileage, PredictionResponseReader::mileage);
    }

    static List<StationAnswer<TruckValue>> trucks(
            String tenantId, PredictionRequest request, PredictionClientResponse response) {
        return read(
                tenantId,
                request,
                request.input().requestType().name(),
                response,
                Station::getTruck,
                PredictionResponseReader::truck);
    }

    private static <R, V> List<StationAnswer<V>> read(
            String tenantId,
            PredictionRequest request,
            @Nullable String planType,
            PredictionClientResponse response,
            Function<Station, @Nullable Result<R>> result,
            Function<R, V> value) {
        requireSame("tenantId", tenantId, response.getTenantId());
        requireSame("requestId", request.requestId(), response.getRequestId());
        requireSame("policySeq", request.policySeq(), response.getPolicySeq());
        requireSame("bundleVersion", request.bundleVersion(), response.getBundleVersion());
        if (!request.input().baseAt().isEqual(require("baseTime", response.getBaseTime()))) {
            throw new IllegalArgumentException("baseTime이 요청과 다릅니다: " + response.getBaseTime());
        }
        if (planType != null) {
            requireSame("planType", planType, response.getPlanType());
        }
        require("cutoff", response.getCutoff());

        List<StationAnswer<V>> answers = new ArrayList<>();
        for (@Nullable Station row : require("stations", response.getStations())) {
            Station station = require("stations[]", row);
            answers.add(answer(station, require("결과", result.apply(station)), value));
        }
        return answers;
    }

    private static <R, V> StationAnswer<V> answer(Station station, Result<R> result, Function<R, V> value) {
        String stationId = requireShort("stationId", require("stationId", station.getStationId()));
        requireShort("centerId", require("centerId", station.getCenterId()));
        require("validFrom", result.getValidFrom());
        require("validUntil", result.getValidUntil());
        R raw = result.getValue();
        return new StationAnswer<>(
                stationId,
                require("available", result.getAvailable()),
                result.getReason(),
                shortOrNull("policy", result.getPolicy()),
                shortOrNull("version", result.getVersion()),
                raw == null ? null : value.apply(raw),
                plan(station.getTruckPlan()));
    }

    private static ForecastValue forecast(Map<String, @Nullable Horizon> value) {
        Map<Integer, HorizonValue> horizons = new HashMap<>();
        for (int minutes : ForecastCheck.HORIZONS) {
            Horizon horizon = value.get(String.valueOf(minutes));
            if (horizon != null) {
                horizons.put(
                        minutes, new HorizonValue(horizon.getRental(), horizon.getGiveback(), horizon.getInventory()));
            }
        }
        return new ForecastValue(horizons);
    }

    private static MileageValue mileage(Mileage value) {
        return new MileageValue(value.getRentalMileage(), value.getReturnMileage());
    }

    private static TruckValue truck(Truck value) {
        return new TruckValue(
                shortOrNull("planId", value.getPlanId()),
                value.getTruckAction(),
                value.getTruckTargetInventory(),
                value.getInterventionPercent());
    }

    private static @Nullable PlanAnswer plan(@Nullable TruckPlan plan) {
        if (plan == null) {
            return null;
        }
        return new PlanAnswer(
                shortOrNull("planId", plan.getPlanId()),
                plan.getPlanFrom(),
                plan.getPlanUntil(),
                plan.getMinInventory(),
                plan.getTargetInventory(),
                plan.getMaxInventory());
    }

    private static void requireSame(String name, Object expected, @Nullable Object actual) {
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException(name + "이(가) 요청과 다릅니다: " + actual);
        }
    }

    private static <T> T require(String name, @Nullable T value) {
        if (value == null) {
            throw new IllegalArgumentException(name + "이(가) 없습니다");
        }
        return value;
    }

    private static String requireShort(String name, String value) {
        if (value.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(name + "이(가) 40자를 넘습니다");
        }
        return value;
    }

    private static @Nullable String shortOrNull(String name, @Nullable String value) {
        return value == null ? null : requireShort(name, value);
    }
}
