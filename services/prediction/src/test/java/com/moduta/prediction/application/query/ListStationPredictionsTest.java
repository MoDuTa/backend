package com.moduta.prediction.application.query;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.center;
import static com.moduta.prediction.RefreshScenario.failed;
import static com.moduta.prediction.RefreshScenario.forecast;
import static com.moduta.prediction.RefreshScenario.forecastsOf;
import static com.moduta.prediction.RefreshScenario.held;
import static com.moduta.prediction.RefreshScenario.heldTarget;
import static com.moduta.prediction.RefreshScenario.mileage;
import static com.moduta.prediction.RefreshScenario.mileagesOf;
import static com.moduta.prediction.RefreshScenario.plan;
import static com.moduta.prediction.RefreshScenario.planId;
import static com.moduta.prediction.RefreshScenario.reply;
import static com.moduta.prediction.RefreshScenario.target;
import static com.moduta.prediction.RefreshScenario.trucksOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.copy.ApplyTenantStatus;
import com.moduta.prediction.application.query.dto.ListStationPredictionsResult;
import com.moduta.prediction.application.query.dto.MileagePolicyResult;
import com.moduta.prediction.application.query.dto.StationPredictionResult;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.forecast.Forecast;
import com.moduta.prediction.domain.refresh.ApiState;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.relocation.Direction;
import com.moduta.prediction.domain.saturation.SaturationLevel;
import com.moduta.prediction.domain.saturation.UnavailableReason;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-01의 관리자 화면(API-PRD-02~04). 08:00 회차에 전체 계획을, 08:10 회차에 트럭 목표를 받는다. */
@PredictionTest
class ListStationPredictionsTest {

    private static final String NEW_STATION = "001-S4";

    @Autowired
    RefreshScenario scenario;

    @Autowired
    ListStationPredictions listStationPredictions;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void reset() {
        scenario.reset();
        moveTo("07:55");
        scenario.stock(S1, 4);
        scenario.stock(S2, 7);
        scenario.stock(S3, 7);
    }

    private void moveTo(String time) {
        clock.moveTo(at(time).toZonedDateTime());
    }

    private ListStationPredictionsResult all() {
        return listStationPredictions.execute(List.of(), null, 100);
    }

    private StationPredictionResult find(String stationId) {
        return listStationPredictions
                .execute(List.of(stationId), null, 100)
                .stations()
                .getFirst();
    }

    /** 08:00 회차의 계획에 대한 목표 */
    private static StationAnswer<TruckValue> target08(
            String stationId, String center, String action, @Nullable Integer stock) {
        return target(stationId, planId(at("08:00"), center), action, stock, null);
    }

    /** 규칙으로 대신 정한 결과 */
    private static <V> StationAnswer<V> withReason(StationAnswer<V> answer, String reason) {
        return new StationAnswer<>(
                answer.stationId(), true, reason, answer.policy(), answer.version(), answer.value(), answer.plan());
    }

    @Test
    @DisplayName("F-PRD-01 재고, 재고 기준, 방향과 목표, 마일리지 정책, 가장 최근 예측값과 세 API의 상태를 함께 답한다")
    void answersEverything() {
        scenario.refresh("08:00");
        scenario.forecasts =
                request -> forecastsOf(request, station -> forecast(station.stationId(), "4.25", "1.5", "-0.25"));
        scenario.refresh("08:10");

        ListStationPredictionsResult result = all();
        assertThat(result.baseAt()).isEqualTo(at("08:10"));
        assertThat(result.refreshStates())
                .extracting(ApiState::apiType)
                .containsExactly(ApiType.FORECAST, ApiType.MILEAGE, ApiType.TRUCK);
        assertThat(result.refreshStates()).allSatisfy(state -> {
            assertThat(state.refreshStatus()).isEqualTo(RefreshStatus.FRESH);
            assertThat(state.lastSuccessBaseAt()).isEqualTo(at("08:10"));
            assertThat(state.statusChangedAt()).isEqualTo(at("08:00"));
        });
        assertThat(result.stations())
                .extracting(StationPredictionResult::getStationId)
                .containsExactly(S1, S2, S3);

        StationPredictionResult station = result.stations().getFirst();
        assertThat(station.isTarget()).isTrue();
        assertThat(station.getSaturationLevel()).isEqualTo(SaturationLevel.SHORTAGE);
        assertThat(station.getUnavailableReason()).isNull();
        assertThat(station.getStockCount()).isEqualTo(4);
        assertThat(station.getStockChangedAt()).isEqualTo(at("07:55"));
        assertThat(station.getCenterId()).isEqualTo("C1");
        assertThat(station.getPlanId()).isEqualTo(planId(at("08:00"), "C1"));
        assertThat(List.of(station.getMinStock(), station.getOptimalStock(), station.getMaxStock()))
                .containsExactly(5, 10, 18);
        assertThat(station.getStandardValidFrom()).isEqualTo(at("08:00"));
        assertThat(station.getStandardValidUntil()).isEqualTo(at("10:00"));
        assertThat(station.getDirection()).isEqualTo(Direction.DEPLOY);
        assertThat(station.getTruckTargetStock()).isEqualTo(9);
        assertThat(station.getTargetValidFrom()).isEqualTo(at("08:10"));
        assertThat(station.getTargetValidUntil()).isEqualTo(at("08:20"));
        assertThat(station.getForecastBaseAt()).isEqualTo(at("08:10"));
        assertThat(station.getForecasts()).extracting(Forecast::horizonMin).containsExactly(30, 60, 120);
        assertThat(station.getForecasts())
                .extracting(Forecast::expectedStock)
                .allMatch(stock -> stock.compareTo(new BigDecimal("-0.25")) == 0);
        assertThat(station)
                .extracting(
                        StationPredictionResult::getForecastReason,
                        StationPredictionResult::getMileageReason,
                        StationPredictionResult::getTruckReason)
                .containsOnlyNulls();
    }

    /** 지급 여부와 금액. 보류와 0P, 정책 없음이 서로 다른 글이 된다 */
    private String mileageOf(String stationId) {
        MileagePolicyResult policy = find(stationId).getMileagePolicy();
        return policy == null
                ? "없음"
                : "%s %s %s %s %s"
                        .formatted(
                                policy.isHeld() ? "보류" : "적용",
                                policy.getRentPaid(),
                                policy.getRentAmount(),
                                policy.getReturnPaid(),
                                policy.getReturnAmount());
    }

    /** 방향과 목표, 그 유효 구간이 있는지 */
    private String targetOf(String stationId) {
        StationPredictionResult station = find(stationId);
        return "%s %s %s"
                .formatted(
                        station.getDirection(),
                        station.getTruckTargetStock(),
                        station.getTargetValidUntil() == null ? "구간 없음" : "구간 있음");
    }

    @Test
    @DisplayName("D-PRD-41 마일리지의 0P, 보류, 누락, 대체 정책을 구분하고 사유를 함께 준다")
    void distinguishesMileage() {
        scenario.station(NEW_STATION, "C2");
        scenario.opsAnswers(
                () -> List.of(center("C1", scenario.now(), S1, S2), center("C2", scenario.now(), S3, NEW_STATION)));
        scenario.mileages = request -> reply(
                mileage(S1, 0, 100), held(S2, "NO_MILEAGE_POLICY"), withReason(mileage(S3, 50, 0), "MILEAGE_FALLBACK"));
        scenario.refresh("08:00");

        assertThat(mileageOf(S1)).isEqualTo("적용 false 0 true 100");
        assertThat(mileageOf(S2)).isEqualTo("보류 null null null null");
        assertThat(mileageOf(S3)).isEqualTo("적용 true 50 false 0");
        assertThat(mileageOf(NEW_STATION)).isEqualTo("보류 null null null null");
        assertThat(all().stations())
                .extracting(StationPredictionResult::getMileageReason)
                .containsExactly(null, "NO_MILEAGE_POLICY", "MILEAGE_FALLBACK", "NOT_IN_RESPONSE");
        assertThat(find(S2).getMileagePolicy().getValidFrom()).isEqualTo(at("08:00"));
        assertThat(find(S2).getMileagePolicy().getValidUntil()).isEqualTo(at("08:10"));
    }

    @Test
    @DisplayName("F-PRD-01 담당 센터를 모르면 세 API 모두 NO_CENTER로 빠진 대여소고 마일리지는 보류다")
    void explainsStationWithoutCenter() {
        scenario.station(NEW_STATION, null);
        scenario.refresh("08:00");

        StationPredictionResult station = find(NEW_STATION);
        assertThat(station.isTarget()).isTrue();
        assertThat(station.getCenterId()).isNull();
        assertThat(station.getUnavailableReason()).isEqualTo(UnavailableReason.NOT_IN_STANDARD);
        assertThat(mileageOf(NEW_STATION)).isEqualTo("보류 null null null null");
        assertThat(station.getForecasts()).isEmpty();
        assertThat(station)
                .extracting(
                        StationPredictionResult::getForecastReason,
                        StationPredictionResult::getMileageReason,
                        StationPredictionResult::getTruckReason)
                .containsOnly("NO_CENTER");
    }

    @Test
    @DisplayName("API-PRD-02 회차의 입력을 모은 뒤에 예측 대상이 된 대여소는 보류가 아니라 정책이 없다")
    void hasNoMileageForStationAddedAfterInput() {
        scenario.refresh("08:00");
        scenario.station(NEW_STATION, "C1");

        StationPredictionResult station = find(NEW_STATION);
        assertThat(station.isTarget()).isTrue();
        assertThat(station.getMileagePolicy()).isNull();
        assertThat(station.getMileageReason()).isNull();
        assertThat(station.getSaturationLevel()).isEqualTo(SaturationLevel.UNAVAILABLE);
        assertThat(station.getUnavailableReason()).isEqualTo(UnavailableReason.NOT_IN_STANDARD);
    }

    @Test
    @DisplayName("F-PRD-01 유효한 마일리지 정책이 있으면 그 회차의 사유를, 끝났으면 가장 최근에 끝난 호출의 사유를 준다")
    void choosesMileageRound() {
        scenario.mileages =
                request -> mileagesOf(request, row -> withReason(mileage(row.stationId(), 50, 0), "MILEAGE_FALLBACK"));
        scenario.refresh("08:00");

        scenario.mileages = request -> mileagesOf(request, row -> held(row.stationId(), "NO_MILEAGE_POLICY"));
        scenario.refresh("08:10");

        moveTo("08:09:59");
        assertThat(mileageOf(S1)).isEqualTo("적용 true 50 false 0");
        assertThat(find(S1).getMileageReason()).isEqualTo("MILEAGE_FALLBACK");
        moveTo("08:10:00");
        assertThat(mileageOf(S1)).isEqualTo("없음");
        assertThat(find(S1).getMileageReason()).isEqualTo("NO_MILEAGE_POLICY");

        scenario.mileages = request -> failed(CallReason.API_TIMEOUT);
        scenario.refresh("08:20");
        assertThat(mileageOf(S1)).isEqualTo("없음");
        assertThat(find(S1).getMileageReason()).isNull();
    }

    @Test
    @DisplayName("R-PRD-06 방향 '없음'과 보류를 구분하고, 보류면 담당 센터의 유효 구간과 사유를 준다")
    void distinguishesDirection() {
        scenario.refresh("08:00");
        scenario.trucks = request -> reply(
                withReason(target08(S1, "C1", "NONE", null), "OFF_SHIFT"),
                heldTarget(S2, null),
                target08(S3, "C2", "PICKUP", 3));
        scenario.refresh("08:10");

        assertThat(targetOf(S1)).isEqualTo("NONE null 구간 있음");
        assertThat(targetOf(S2)).isEqualTo("null null 구간 있음");
        assertThat(targetOf(S3)).isEqualTo("COLLECT 3 구간 있음");
        assertThat(all().stations())
                .extracting(StationPredictionResult::getTruckReason)
                .containsExactly("OFF_SHIFT", "OPERATIONS_UNAVAILABLE", null);
    }

    @Test
    @DisplayName("F-PRD-01 목표의 유효 구간이 끝나면 방향과 목표를 비우고 가장 최근에 끝난 트럭 호출의 사유를 준다")
    void clearsExpiredTarget() {
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> withReason(
                        target(
                                row.stationId(),
                                planId(sent.input().baseAt(), row.centerId()),
                                "DELIVERY",
                                9,
                                plan(
                                        planId(sent.input().baseAt(), row.centerId()),
                                        sent.input().baseAt(),
                                        5,
                                        10,
                                        18)),
                        "TRUCK_FALLBACK"));
        scenario.refresh("08:00");
        assertThat(targetOf(S1)).isEqualTo("DEPLOY 9 구간 있음");
        assertThat(find(S1).getTruckReason()).isEqualTo("TRUCK_FALLBACK");

        moveTo("08:10");
        assertThat(targetOf(S1)).isEqualTo("null null 구간 없음");
        assertThat(find(S1).getTruckReason()).isEqualTo("TRUCK_FALLBACK");

        scenario.trucks = request -> trucksOf(request, (sent, row) -> heldTarget(row.stationId(), null));
        scenario.refresh("08:20");
        StationPredictionResult station = find(S1);
        assertThat(targetOf(S1)).isEqualTo("null null 구간 없음");
        assertThat(station.getTruckReason()).isEqualTo("OPERATIONS_UNAVAILABLE");
        assertThat(station.getPlanId()).isEqualTo(planId(at("08:00"), "C1"));
        assertThat(station.getSaturationLevel()).isEqualTo(SaturationLevel.SHORTAGE);
    }

    @Test
    @DisplayName("F-PRD-01 센터의 목표를 통째로 버렸으면 보류된 대여소까지 그 센터의 모든 대여소에 같은 사유를 준다")
    void explainsDiscardedCenter() {
        scenario.refresh("08:00");
        scenario.trucks = request -> reply(
                target(S1, "other-plan", "DELIVERY", 9, null), heldTarget(S2, null), target08(S3, "C2", "PICKUP", 3));
        scenario.refresh("08:10");

        assertThat(all().stations())
                .extracting(StationPredictionResult::getTruckReason)
                .containsExactly("PLAN_MISMATCH", "PLAN_MISMATCH", null);
        assertThat(targetOf(S1)).isEqualTo("null null 구간 없음");
    }

    @Test
    @DisplayName("R-PRD-03 재고 기준이 검증에서 버려진 대여소와 재고 기록이 없는 대여소만 예측 불가다")
    void explainsUnavailable() {
        scenario.trucks = request -> trucksOf(request, (sent, row) -> {
            String planId = planId(sent.input().baseAt(), row.centerId());
            int max = row.stationId().equals(S1) ? 999 : 18;
            return heldTarget(row.stationId(), plan(planId, sent.input().baseAt(), 5, 10, max));
        });
        scenario.run("DELETE FROM station_stock WHERE station_id = '%s'".formatted(S2));
        scenario.refresh("08:00");

        List<StationPredictionResult> stations = all().stations();
        assertThat(stations)
                .extracting(StationPredictionResult::getUnavailableReason)
                .containsExactly(UnavailableReason.NOT_IN_STANDARD, UnavailableReason.NO_STOCK, null);
        assertThat(stations)
                .extracting(StationPredictionResult::getTruckReason)
                .containsExactly("BAD_STANDARD", "OPERATIONS_UNAVAILABLE", "OPERATIONS_UNAVAILABLE");
        assertThat(stations.get(0).getPlanId()).isNull();
        assertThat(stations.get(0).getStockCount()).isEqualTo(4);
        assertThat(stations.get(1).getStockCount()).isNull();
        assertThat(stations.get(1).getMaxStock()).isEqualTo(18);
    }

    @Test
    @DisplayName("F-PRD-01 이번 수요 예측이 보류되면 앞 회차의 예측값과 이번 사유를 준다")
    void keepsLatestForecast() {
        scenario.refresh("08:00");
        scenario.forecasts = request -> forecastsOf(
                request,
                row -> row.stationId().equals(S1) ? held(S1, "MODEL_ERROR") : forecast(row.stationId(), "1", "1", "1"));
        scenario.refresh("08:10");

        assertThat(find(S1).getForecastBaseAt()).isEqualTo(at("08:00"));
        assertThat(find(S1).getForecasts()).hasSize(3);
        assertThat(find(S1).getForecastReason()).isEqualTo("MODEL_ERROR");
        assertThat(find(S2).getForecastBaseAt()).isEqualTo(at("08:10"));
        assertThat(find(S2).getForecastReason()).isNull();
    }

    @Test
    @DisplayName("F-PRD-01 이번 수요 예측 호출이 통째로 실패하면 앞 예측값을 주고 사유는 없다")
    void keepsForecastWhenCallFails() {
        scenario.refresh("08:00");
        scenario.forecasts = request -> failed(CallReason.API_TIMEOUT);
        scenario.refresh("08:10");

        assertThat(find(S1).getForecastBaseAt()).isEqualTo(at("08:00"));
        assertThat(find(S1).getForecasts()).hasSize(3);
        assertThat(find(S1).getForecastReason()).isNull();
        assertThat(all().refreshStates().getFirst().refreshStatus()).isEqualTo(RefreshStatus.DELAYED);
    }

    @Test
    @DisplayName("D-PRD-19 늦게 받은 정책과 목표는 저장한 시각부터, 늦게 받은 계획의 초기 목표는 계획의 시작부터 유효하다")
    void answersLatePeriods() {
        scenario.trucks = request -> {
            scenario.passUntil(at("08:00:20"));
            return trucksOf(request, RefreshScenario::truck);
        };
        scenario.refresh("08:00");
        assertThat(find(S1).getTargetValidFrom()).isEqualTo(at("08:00"));
        assertThat(find(S1).getTargetValidUntil()).isEqualTo(at("08:10"));

        scenario.trucks = request -> {
            scenario.passUntil(at("08:10:20"));
            return trucksOf(request, RefreshScenario::truck);
        };
        scenario.mileages = request -> {
            scenario.passUntil(at("08:10:20"));
            return mileagesOf(request, row -> mileage(row.stationId(), 100, 0));
        };
        scenario.refresh("08:10");
        assertThat(find(S1).getTargetValidFrom()).isEqualTo(at("08:10:20"));
        assertThat(find(S1).getMileagePolicy().getValidFrom()).isEqualTo(at("08:10:20"));

        moveTo("08:10:19");
        assertThat(targetOf(S1)).isEqualTo("null null 구간 없음");
        assertThat(mileageOf(S1)).isEqualTo("없음");
    }

    @Test
    @DisplayName("F-PRD-01 다음 회차의 트럭 호출이 경계 전에 먼저 실패해도 지금 유효한 목표와 그 사유를 준다")
    void keepsValidTargetWhenNextCallFails() {
        scenario.refresh("08:00");
        scenario.trucks = request -> reply(
                withReason(target08(S1, "C1", "DELIVERY", 9), "TRUCK_FALLBACK"),
                heldTarget(S2, null),
                target08(S3, "C2", "PICKUP", 3));
        scenario.refresh("08:10");
        scenario.trucks = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:20");

        moveTo("08:19:59");
        assertThat(targetOf(S1)).isEqualTo("DEPLOY 9 구간 있음");
        assertThat(find(S1).getTruckReason()).isEqualTo("TRUCK_FALLBACK");
        assertThat(find(S2).getTruckReason()).isEqualTo("OPERATIONS_UNAVAILABLE");
        moveTo("08:20:00");
        assertThat(targetOf(S1)).isEqualTo("null null 구간 없음");
        assertThat(find(S2).getTruckReason()).isNull();
    }

    @Test
    @DisplayName("F-PRD-01 재고 기준을 하나도 받지 못한 센터의 대여소는 NO_STANDARD, 목표만 버린 대여소는 BAD_TARGET이다")
    void explainsMissingStandardAndBadTarget() {
        scenario.trucks = request -> trucksOf(request, (sent, row) -> {
            String planId = planId(sent.input().baseAt(), row.centerId());
            var standard = plan(planId, sent.input().baseAt(), 5, 10, 18);
            return switch (row.stationId()) {
                case S1 -> target(S1, planId, "DELIVERY", -1, standard);
                case S2 -> target(S2, planId, "DELIVERY", 9, standard);
                default -> heldTarget(S3, null);
            };
        });
        scenario.refresh("08:00");

        assertThat(all().stations())
                .extracting(StationPredictionResult::getTruckReason)
                .containsExactly("BAD_TARGET", null, "NO_STANDARD");
        assertThat(targetOf(S1)).isEqualTo("null null 구간 있음");
        assertThat(find(S1).getMaxStock()).isEqualTo(18);
        assertThat(find(S3).getUnavailableReason()).isEqualTo(UnavailableReason.NOT_IN_STANDARD);
    }

    @Test
    @DisplayName("D-PRD-33 계획을 받은 뒤 담당 센터가 바뀐 대여소는 새 센터 번호와, 이미 받은 계획의 재고 기준과 목표를 준다")
    void answersStationMovedToOtherCenter() {
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET center_id = 'C2' WHERE station_id = '%s'".formatted(S1));

        StationPredictionResult station = find(S1);
        assertThat(station.getCenterId()).isEqualTo("C2");
        assertThat(station.getPlanId()).isEqualTo(planId(at("08:00"), "C1"));
        assertThat(targetOf(S1)).isEqualTo("DEPLOY 9 구간 있음");
        assertThat(station.getTruckReason()).isNull();
    }

    @Test
    @DisplayName("D-PRD-26 직전 재고 기준은 포화도 단계에만 쓰고 계획 번호와 최소·적정·최대 재고로는 주지 않는다")
    void usesLastStandardOnlyForLevel() {
        scenario.refresh("08:00");
        AtomicReference<StationPredictionResult> waiting = new AtomicReference<>();
        scenario.trucks = request -> {
            scenario.passUntil(at("10:00:20"));
            waiting.set(find(S1));
            return failed(CallReason.API_TIMEOUT);
        };
        scenario.refresh("10:00");

        StationPredictionResult station = waiting.get();
        assertThat(station.getSaturationLevel()).isEqualTo(SaturationLevel.SHORTAGE);
        assertThat(station.getUnavailableReason()).isNull();
        assertThat(station)
                .extracting(
                        StationPredictionResult::getPlanId,
                        StationPredictionResult::getMinStock,
                        StationPredictionResult::getOptimalStock,
                        StationPredictionResult::getMaxStock,
                        StationPredictionResult::getStandardValidFrom,
                        StationPredictionResult::getStandardValidUntil)
                .containsOnlyNulls();
        assertThat(find(S1).getUnavailableReason()).isEqualTo(UnavailableReason.NO_VALID_STANDARD);
    }

    @Test
    @DisplayName("F-PRD-01 첫 회차 전에도 세 API의 상태를 비워 답한다")
    void answersBeforeFirstRefresh() {
        scenario.run("DELETE FROM prediction_state");

        ListStationPredictionsResult result = all();
        assertThat(result.baseAt()).isNull();
        assertThat(result.refreshStates())
                .containsExactly(
                        new ApiState(ApiType.FORECAST, null, null, null),
                        new ApiState(ApiType.MILEAGE, null, null, null),
                        new ApiState(ApiType.TRUCK, null, null, null));
        assertThat(result.stations()).hasSize(3).allSatisfy(station -> {
            assertThat(station.getUnavailableReason()).isEqualTo(UnavailableReason.NO_VALID_STANDARD);
            assertThat(station.getForecasts()).isEmpty();
            assertThat(station.getMileagePolicy()).isNull();
        });
    }

    @Test
    @DisplayName("API-PRD-02 대여소를 고르면 예측 대상이 아닌 대여소도 번호순으로 함께, 번호 말고는 비워 답한다")
    void answersChosenStations() {
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET status = 'CLOSED' WHERE station_id = '%s'".formatted(S1));

        ListStationPredictionsResult result =
                listStationPredictions.execute(List.of(S3, "001-S9", S1, S3), "쓰지 않는 커서", 1);
        assertThat(result.stations())
                .extracting(StationPredictionResult::getStationId, StationPredictionResult::isTarget)
                .containsExactly(tuple(S1, false), tuple(S3, true), tuple("001-S9", false));
        assertThat(result.nextCursor()).isNull();
        assertThat(result.stations().getFirst())
                .usingRecursiveComparison()
                .isEqualTo(StationPredictionResult.notTarget(S1));
        assertThat(result.stations().getFirst().getForecasts()).isNull();
        assertThat(all().stations())
                .extracting(StationPredictionResult::getStationId)
                .containsExactly(S2, S3);
    }

    @Test
    @DisplayName("F-PRD-01 3단계 지자체가 예측 갱신 대상이 아니면 목록이 비고, 고른 대여소는 예측 대상이 아니다")
    void answersNothingForTenantOutOfTarget() {
        scenario.refresh("08:00");
        applyTenantStatus.execute(PredictionTestConfig.tenant(2, "ENDED"));

        assertThat(all().stations()).isEmpty();
        assertThat(find(S1).isTarget()).isFalse();
    }

    @Test
    @DisplayName("API-PRD-02 대여소 번호순으로 나눠 주고, 크기를 바꾼 커서와 서버가 주지 않은 커서는 거절한다")
    void pages() {
        ListStationPredictionsResult first = listStationPredictions.execute(List.of(), null, 2);
        assertThat(first.stations())
                .extracting(StationPredictionResult::getStationId)
                .containsExactly(S1, S2);
        assertThat(first.size()).isEqualTo(2);

        ListStationPredictionsResult last = listStationPredictions.execute(List.of(), first.nextCursor(), 2);
        assertThat(last.stations())
                .extracting(StationPredictionResult::getStationId)
                .containsExactly(S3);
        assertThat(last.nextCursor()).isNull();

        assertRejected(first.nextCursor(), 3);
        assertRejected("MDAx", 2);
    }

    private void assertRejected(String cursor, int size) {
        assertThatThrownBy(() -> listStationPredictions.execute(List.of(), cursor, size))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(PredictionErrorCode.PRD_INVALID_INPUT));
    }
}
