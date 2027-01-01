package com.moduta.prediction.application.query;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.failed;
import static com.moduta.prediction.RefreshScenario.heldTarget;
import static com.moduta.prediction.RefreshScenario.plan;
import static com.moduta.prediction.RefreshScenario.planId;
import static com.moduta.prediction.RefreshScenario.trucksOf;
import static com.moduta.prediction.domain.saturation.SaturationLevel.NORMAL;
import static com.moduta.prediction.domain.saturation.SaturationLevel.SATURATED;
import static com.moduta.prediction.domain.saturation.SaturationLevel.SHORTAGE;
import static com.moduta.prediction.domain.saturation.SaturationLevel.UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.copy.ApplyTenantStatus;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult;
import com.moduta.prediction.application.query.dto.GetSaturationLevelsResult.Station;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.saturation.SaturationLevel;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-01의 시민 지도. 재고 기준은 모두 최소 5, 적정 10, 최대 18이다. */
@PredictionTest
class GetSaturationLevelsTest {

    @Autowired
    RefreshScenario scenario;

    @Autowired
    GetSaturationLevels getSaturationLevels;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    MovableClock clock;

    @BeforeEach
    void reset() {
        scenario.reset();
        scenario.stock(S1, 4);
        scenario.stock(S2, 18);
        scenario.stock(S3, 19);
    }

    private SaturationLevel levelOf(String stationId) {
        return getSaturationLevels
                .execute(List.of(stationId))
                .stations()
                .getFirst()
                .saturationLevel();
    }

    private void moveTo(String time) {
        clock.moveTo(at(time).toZonedDateTime());
    }

    @Test
    @DisplayName("F-PRD-01 3단계 최신 재고로 단계를 정해 요청한 순서로, 같은 번호는 한 번만 답한다")
    void answersLevels() {
        scenario.refresh("08:00");

        GetSaturationLevelsResult result = getSaturationLevels.execute(List.of(S3, S1, S2, S1));
        assertThat(result.baseAt()).isEqualTo(at("08:00"));
        assertThat(result.stations())
                .containsExactly(new Station(S3, SATURATED), new Station(S1, SHORTAGE), new Station(S2, NORMAL));

        scenario.stock(S3, 10);
        assertThat(levelOf(S3)).isEqualTo(NORMAL);
    }

    @Test
    @DisplayName("F-PRD-01 첫 회차 전에는 마지막 갱신 시각이 없고 모두 예측 불가다")
    void answersBeforeFirstRefresh() {
        scenario.run("DELETE FROM prediction_state");

        GetSaturationLevelsResult result = getSaturationLevels.execute(List.of(S1));
        assertThat(result.baseAt()).isNull();
        assertThat(result.stations()).containsExactly(new Station(S1, UNAVAILABLE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAIT_INSTALL", "PAUSED", "CLOSED"})
    @DisplayName("F-PRD-01 3단계 운영하지 않는 대여소와 사본에 없는 대여소는 예측 불가가 아니라 결과가 없다")
    void answersNothingForStationOutOfTarget(String status) {
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET status = '%s' WHERE station_id = '%s'".formatted(status, S1));

        assertThat(getSaturationLevels.execute(List.of(S1, "002-S9", S2)).stations())
                .containsExactly(new Station(S1, null), new Station("002-S9", null), new Station(S2, NORMAL));
    }

    @Test
    @DisplayName("F-PRD-01 3단계 지자체가 운영을 끝냈거나 상태를 아직 모르면 모든 대여소의 결과가 없다")
    void answersNothingForTenantOutOfTarget() {
        scenario.refresh("08:00");
        applyTenantStatus.execute(PredictionTestConfig.tenant(2, "ENDED"));
        assertThat(levelOf(S1)).isNull();

        scenario.run("DELETE FROM tenant_snapshot");
        assertThat(levelOf(S1)).isNull();
    }

    @Test
    @DisplayName("R-PRD-01 운영을 중지한 지자체의 대여소는 계속 예측 대상이다")
    void answersPausedTenant() {
        scenario.refresh("08:00");
        applyTenantStatus.execute(PredictionTestConfig.tenant(2, "PAUSED"));
        assertThat(levelOf(S1)).isEqualTo(SHORTAGE);
    }

    @Test
    @DisplayName("D-PRD-42 마지막 갱신 시각은 트럭 호출이 실패하면 그대로고, 목표가 모두 보류돼도 재고 기준을 저장했으면 바뀐다")
    void keepsBaseAtWhenNothingSaved() {
        scenario.refresh("08:00");
        scenario.trucks = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:10");
        assertThat(getSaturationLevels.execute(List.of(S2)).baseAt()).isEqualTo(at("08:00"));
        assertThat(levelOf(S2)).isEqualTo(NORMAL);

        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> heldTarget(
                        row.stationId(),
                        plan(
                                planId(sent.input().baseAt(), row.centerId()),
                                sent.input().baseAt(),
                                1,
                                2,
                                3)));
        scenario.refresh("10:00");
        assertThat(getSaturationLevels.execute(List.of(S2)).baseAt()).isEqualTo(at("10:00"));
        assertThat(levelOf(S2)).isEqualTo(SATURATED);
    }

    @Test
    @DisplayName("D-PRD-26 2시간 경계에 트럭 호출이 끝나지 않았으면 직전 재고 기준을, 끝나면 새 재고 기준을 쓴다")
    void keepsLastStandardUntilTruckCallEnds() {
        scenario.refresh("08:00");
        AtomicReference<SaturationLevel> waiting = new AtomicReference<>();
        scenario.trucks = request -> {
            scenario.passUntil(at("10:00:20"));
            waiting.set(levelOf(S2));
            return trucksOf(
                    request,
                    (sent, row) -> heldTarget(
                            row.stationId(),
                            plan(
                                    planId(sent.input().baseAt(), row.centerId()),
                                    sent.input().baseAt(),
                                    1,
                                    2,
                                    3)));
        };
        scenario.refresh("10:00");

        assertThat(waiting).hasValue(NORMAL);
        assertThat(levelOf(S2)).isEqualTo(SATURATED);
    }

    @Test
    @DisplayName("D-PRD-26 경계 회차의 트럭 호출이 재고 기준을 저장하지 못하고 끝나면 적용 구간이 끝나는 때부터 예측 불가다")
    void endsLastStandardWhenTruckCallFails() {
        scenario.refresh("08:00");
        scenario.trucks = request -> failed(CallReason.API_TIMEOUT);
        scenario.refresh("10:00");

        moveTo("09:59:59");
        assertThat(levelOf(S2)).isEqualTo(NORMAL);
        moveTo("10:00:00");
        assertThat(levelOf(S2)).isEqualTo(UNAVAILABLE);
    }

    @Test
    @DisplayName("R-PRD-03 경계 회차를 시작하지 못해 호출 기록이 없어도 다음 10분 경계까지 직전 재고 기준을 쓴다")
    void keepsLastStandardWithoutCall() {
        scenario.refresh("08:00");

        moveTo("10:09:59");
        assertThat(levelOf(S2)).isEqualTo(NORMAL);
        moveTo("10:10:00");
        assertThat(levelOf(S2)).isEqualTo(UNAVAILABLE);
    }

    @ParameterizedTest
    @CsvSource({"10:09:59,NORMAL", "10:10:00,UNAVAILABLE"})
    @DisplayName("D-PRD-26 트럭 호출이 끝나지 않아도 다음 10분 경계부터는 직전 재고 기준을 쓰지 않는다")
    void endsLastStandardAtNextBoundary(String time, SaturationLevel level) {
        scenario.refresh("08:00");
        AtomicReference<SaturationLevel> waiting = new AtomicReference<>();
        scenario.trucks = request -> {
            scenario.passUntil(at(time));
            waiting.set(levelOf(S2));
            return failed(CallReason.API_TIMEOUT);
        };
        scenario.refresh("10:00");

        assertThat(waiting).hasValue(level);
    }
}
