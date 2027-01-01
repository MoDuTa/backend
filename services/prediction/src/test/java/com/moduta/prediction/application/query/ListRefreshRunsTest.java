package com.moduta.prediction.application.query;

import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.failed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.query.dto.ListRefreshRunsResult;
import com.moduta.prediction.application.query.dto.RefreshRunResult;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.QueryPeriod;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.RefreshCall;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-02 갱신 기록 */
@PredictionTest
class ListRefreshRunsTest {

    private static final QueryPeriod MORNING = new QueryPeriod(at("08:00"), at("09:00"));

    @Autowired
    RefreshScenario scenario;

    @Autowired
    ListRefreshRuns listRefreshRuns;

    @Autowired
    CursorCodec cursors;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    private static List<OffsetDateTime> baseAts(ListRefreshRunsResult result) {
        return result.runs().stream()
                .map(row -> row.run().baseAt().withOffsetSameInstant(at("08:00").getOffset()))
                .toList();
    }

    @Test
    @DisplayName("F-PRD-02 3단계 회차마다 세 API의 결과와 사유, 저장한 수를 API 순서대로 보여 준다")
    void showsCalls() {
        scenario.mileages = request -> failed(CallReason.API_TIMEOUT);
        scenario.refresh("08:00");

        RefreshRunResult result =
                listRefreshRuns.execute(MORNING, null, null, 144).runs().getFirst();

        assertThat(result.run().status()).isEqualTo("FINISHED");
        assertThat(result.run().inputStationCount()).isEqualTo(3);
        assertThat(result.run().startedAt()).isEqualTo(at("07:57:30"));
        assertThat(result.calls())
                .extracting(RefreshCall::apiType)
                .containsExactly(ApiType.FORECAST, ApiType.MILEAGE, ApiType.TRUCK);
        RefreshCall mileage = result.calls().get(1);
        assertThat(mileage.status()).isEqualTo("FAILED");
        assertThat(mileage.reason()).isEqualTo("API_TIMEOUT");
        assertThat(mileage.attemptCount()).isEqualTo(2);
        assertThat(mileage.stateAfter()).isNull();
        RefreshCall truck = result.calls().get(2);
        assertThat(truck.requestType()).isEqualTo("FULL_PLAN");
        assertThat(truck.bundleVersion()).isEqualTo(RefreshScenario.BUNDLE);
        assertThat(truck.standardStationCount()).isEqualTo(3);
        assertThat(truck.stateAfter()).isEqualTo("FRESH");
    }

    @Test
    @DisplayName("API-PRD-05 기간의 시작은 넣고 끝은 뺀 회차를 최근 것부터 커서로 나눠 주고, 기간 밖은 빈 목록이다")
    void pages() {
        for (String base : List.of("07:50", "08:00", "08:10", "08:20", "08:30")) {
            scenario.refresh(base);
        }
        QueryPeriod period = new QueryPeriod(at("08:00"), at("08:30"));

        ListRefreshRunsResult first = listRefreshRuns.execute(period, null, null, 2);
        ListRefreshRunsResult last = listRefreshRuns.execute(period, null, first.nextCursor(), 2);

        assertThat(baseAts(first)).containsExactly(at("08:20"), at("08:10"));
        assertThat(baseAts(last)).containsExactly(at("08:00"));
        assertThat(last.runs().getFirst().calls()).hasSize(3);
        assertThat(last.nextCursor()).isNull();
        assertThat(listRefreshRuns
                        .execute(new QueryPeriod(at("10:00"), at("11:00")), null, null, 2)
                        .runs())
                .isEmpty();
    }

    @Test
    @DisplayName("F-PRD-02 입력 보존 기간 90일이 지난 회차는 아직 지우지 않았어도 주지 않고, 90일이 된 회차는 준다")
    void hidesExpired() {
        OffsetDateTime oldest = OffsetDateTime.parse("2026-09-30T09:00:00+09:00");
        for (OffsetDateTime baseAt : List.of(oldest.minusHours(1), oldest.minusMinutes(10), oldest)) {
            scenario.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('" + baseAt + "', '" + baseAt + "')");
        }

        assertThat(listRefreshRuns
                        .execute(new QueryPeriod(oldest.minusDays(1), oldest), null, null, 144)
                        .runs())
                .isEmpty();
        assertThat(baseAts(listRefreshRuns.execute(
                        new QueryPeriod(oldest.minusDays(1), oldest.plusDays(1)), null, null, 144)))
                .containsExactly(oldest);
    }

    @Test
    @DisplayName("PRD_INVALID_INPUT 조건을 바꾼 커서와 기간 밖을 가리키게 고친 커서는 거절한다")
    void rejectsCursor() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        String cursor = listRefreshRuns.execute(MORNING, null, null, 1).nextCursor();
        Object[] conditions = {
            "API-PRD-05", "001", MORNING.from().toInstant(), MORNING.to().toInstant(), null, 1
        };
        String forged = cursors.encode(OffsetDateTime.parse("+294277-01-01T00:00:00Z"), conditions);

        assertInvalid(() -> listRefreshRuns.execute(MORNING, RefreshScenario.BUNDLE, cursor, 1));
        assertInvalid(() -> listRefreshRuns.execute(MORNING, null, forged, 1));
        assertInvalid(() -> listRefreshRuns.execute(MORNING, null, "?", 1));
    }

    private static void assertInvalid(Runnable query) {
        assertThatThrownBy(query::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(PredictionErrorCode.PRD_INVALID_INPUT));
    }

    @Test
    @DisplayName("D-PRD-29 묶음 버전을 주면 그 버전으로 부른 호출이 있는 회차만 세 호출과 함께 준다. 건너뛴 회차는 호출이 없다")
    void filtersByBundle() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        scenario.run("UPDATE refresh_call SET bundle_version = 'bundle-2' WHERE api_type = 'TRUCK' AND base_at = '"
                + at("08:10") + "'");
        scenario.run("UPDATE tenant_snapshot SET current_status = 'ENDED', is_refresh_target = false");
        scenario.refresh("08:20");

        ListRefreshRunsResult filtered = listRefreshRuns.execute(MORNING, "bundle-2", null, 144);
        ListRefreshRunsResult all = listRefreshRuns.execute(MORNING, null, null, 144);

        assertThat(baseAts(filtered)).containsExactly(at("08:10"));
        assertThat(filtered.runs().getFirst().calls()).hasSize(3);
        assertThat(baseAts(all)).containsExactly(at("08:20"), at("08:10"), at("08:00"));
        assertThat(all.runs().getFirst().run().reason()).isEqualTo("TENANT_NOT_TARGET");
        assertThat(all.runs().getFirst().calls()).isEmpty();
    }
}
