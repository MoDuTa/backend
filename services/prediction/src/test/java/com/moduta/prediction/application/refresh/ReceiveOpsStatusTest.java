package com.moduta.prediction.application.refresh;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.center;
import static com.moduta.prediction.RefreshScenario.work;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.domain.refresh.CenterInput;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-05 2단계: 운행 현황과 담당 센터 */
@PredictionTest
class ReceiveOpsStatusTest {

    @Autowired
    RefreshScenario scenario;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    private List<String> centers() {
        return rows.texts("SELECT station_id || ' ' || coalesce(center_id, '-') FROM station_copy ORDER BY station_id");
    }

    private List<String> omissions(String base) {
        return rows.texts("""
                SELECT reason || coalesce(' ' || station_id, '') || coalesce(' ' || center_id, '') FROM refresh_omission
                WHERE stage = 'INPUT' AND base_at = '%s' ORDER BY 1
                """.formatted(at(base)));
    }

    private List<String> centersWithOps() {
        return scenario.input().centers().stream()
                .filter(center -> center.ops() != null)
                .map(CenterInput::centerId)
                .collect(Collectors.toList());
    }

    @Test
    @DisplayName("F-PRD-05 2단계 현황을 받아 저장하고, 요청에 넣은 대여소의 남은 작업만 담는다")
    void savesOps() {
        scenario.run("UPDATE station_copy SET status = 'PAUSED' WHERE station_id = '001-S2'");
        scenario.opsAnswers(() -> List.of(
                new OpsCenterReport(
                        "C1", at("08:27:10"), 42L, 3, 1, 12, 2, -4, List.of(work(S1, 4, 0), work(S2, 0, 2))),
                center("C2", scenario.now(), S3)));
        scenario.refresh("08:30");

        assertThat(rows.row("SELECT * FROM ops_snapshot WHERE center_id = 'C1'"))
                .containsEntry("fieldops_plan_version", 42L)
                .containsEntry("active_vehicle_count", 3)
                .containsEntry("manual_recovery_vehicle_count", 1)
                .containsEntry("free_capacity", -4)
                .containsEntry("is_stale", false);
        assertThat(rows.texts("""
                SELECT station_id || ' ' || pending_deploy_qty || ' ' || pending_collect_qty FROM ops_snapshot_station
                WHERE center_id = 'C1' ORDER BY 1
                """)).containsExactly("001-S1 4 0", "001-S2 0 2");
        CenterInput sent = scenario.input().centers().getFirst();
        assertThat(sent.ops().stations()).extracting("stationId").containsExactly(S1);
        assertThat(scenario.input().opsReceivedAt()).isEqualTo(at("08:27:30"));
    }

    @Test
    @DisplayName("F-PRD-05 E8 field-ops가 답하지 않으면 모든 센터를 현황 없음으로 두고 계속한다")
    void continuesWithoutOps() {
        scenario.opsAnswers(() -> {
            throw new IllegalStateException("응답 없음");
        });
        scenario.refresh("08:30");

        assertThat(omissions("08:30")).containsExactly("NO_OPS C1", "NO_OPS C2");
        assertThat(centersWithOps()).isEmpty();
        assertThat(rows.count("ops_snapshot")).isZero();
        assertThat(rows.row("SELECT * FROM refresh_run")).containsEntry("no_ops_center_count", 2);
        assertThat(rows.texts("SELECT status FROM refresh_call WHERE api_type = 'MILEAGE'"))
                .containsExactly("SUCCEEDED");
        assertThat(centers()).containsExactly("001-S1 C1", "001-S2 C1", "001-S3 C2");
    }

    @ParameterizedTest
    @CsvSource({
        "08:18:00, true",
        "08:18:01, false",
        "08:27:30, false",
        "08:27:31, true",
    })
    @DisplayName("R-PRD-05 현황 시각이 유효 시간 밖이거나 받은 시각보다 늦으면 저장하되 그 센터를 현황 없음으로 둔다")
    void marksStale(String statusAt, boolean isStale) {
        scenario.opsAnswers(() -> List.of(center("C1", at(statusAt), S1, S2), center("C2", scenario.now(), S3)));
        scenario.refresh("08:30");

        assertThat(rows.row("SELECT is_stale FROM ops_snapshot WHERE center_id = 'C1'"))
                .containsEntry("is_stale", isStale);
        assertThat(omissions("08:30")).isEqualTo(isStale ? List.of("STALE_OPS C1") : List.of());
        assertThat(centersWithOps()).isEqualTo(isStale ? List.of("C2") : List.of("C1", "C2"));
    }

    @Test
    @DisplayName("R-PRD-05 현황을 입력을 모으는 시각에 받았으면 현황 없음이다. AI 서버가 요청 전체를 거절하기 때문이다")
    void treatsLateOpsAsStale() {
        scenario.opsAnswers(() -> {
            OffsetDateTime statusAt = scenario.now();
            scenario.passUntil(at("08:28"));
            return List.of(center("C1", statusAt, S1, S2), center("C2", statusAt, S3));
        });
        scenario.refresh("08:30");
        assertThat(omissions("08:30")).containsExactly("STALE_OPS C1", "STALE_OPS C2");
    }

    @Test
    @DisplayName("D-PRD-33 받은 목록으로 담당 센터를 맞춘다. 모든 센터가 왔으면 목록에 없는 대여소의 담당은 비운다")
    void alignsCenters() {
        scenario.opsAnswers(() -> List.of(center("C1", scenario.now(), S2), center("C2", scenario.now(), S1)));
        scenario.refresh("08:30");
        assertThat(centers()).containsExactly("001-S1 C2", "001-S2 C1", "001-S3 -");
        assertThat(omissions("08:30")).containsExactly("NO_CENTER 001-S3");
    }

    @Test
    @DisplayName("D-PRD-33 일부 센터만 왔거나 잘못된 센터가 있으면 바꾸기만 하고 비우지 않는다")
    void doesNotClearOnPartialAnswer() {
        scenario.opsAnswers(() -> List.of(center("C1", scenario.now(), S1)));
        scenario.refresh("08:30");
        assertThat(centers()).containsExactly("001-S1 C1", "001-S2 C1", "001-S3 C2");
        assertThat(omissions("08:30")).containsExactly("NO_OPS C2");

        scenario.opsAnswers(() ->
                List.of(center("C1", scenario.now(), S1), center("C2", scenario.now(), S3), center("C3", null, S2)));
        scenario.refresh("08:40");
        assertThat(centers()).containsExactly("001-S1 C1", "001-S2 C1", "001-S3 C2");
    }

    @Test
    @DisplayName("D-PRD-33 회차가 실패해도 맞춘 담당 센터는 남는다")
    void keepsCentersOfFailedRound() {
        scenario.run("UPDATE station_copy SET center_id = NULL");
        scenario.mileages = request -> {
            throw new IllegalStateException("예상하지 못한 오류");
        };
        scenario.refresh("08:30");
        assertThat(centers()).containsExactly("001-S1 C1", "001-S2 C1", "001-S3 C2");
        assertThat(rows.texts("SELECT api_type || status FROM refresh_call ORDER BY 1"))
                .containsExactly("FORECASTSUCCEEDED", "MILEAGERUNNING", "TRUCKSUCCEEDED");

        scenario.mileages =
                request -> RefreshScenario.mileagesOf(request, row -> RefreshScenario.mileage(row.stationId(), 100, 0));
        scenario.refresh("08:40");
        assertThat(rows.texts("SELECT status || reason FROM refresh_call WHERE reason IS NOT NULL"))
                .containsExactly("FAILEDABANDONED");
    }

    @Test
    @DisplayName("F-PRD-05 2단계 두 센터가 같은 대여소를 담거나 값이 비면 그 센터만 현황 없음이다. 나머지는 쓴다")
    void rejectsBadCenters() {
        scenario.station("001-S4", "C3");
        scenario.opsAnswers(() -> List.of(
                center("C1", scenario.now(), S1, S2, S3),
                center("C2", scenario.now(), S3),
                center("C3", scenario.now(), "001-S4")));
        scenario.refresh("08:30");
        assertThat(omissions("08:30")).containsExactly("NO_OPS C1", "NO_OPS C2");
        assertThat(rows.texts("SELECT center_id FROM ops_snapshot")).containsExactly("C3");
        assertThat(centers()).containsExactly("001-S1 C1", "001-S2 C1", "001-S3 C2", "001-S4 C3");
    }
}
