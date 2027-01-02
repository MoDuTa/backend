package com.moduta.prediction.application.query;

import static com.moduta.prediction.RefreshScenario.S1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.domain.PredictionErrorCode;
import com.moduta.prediction.domain.relocation.CenterPlanStateRepository;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.simple.JdbcClient;

@PredictionTest
class SnapshotReaderTest {

    @Autowired
    RefreshScenario scenario;

    @Autowired
    SnapshotReader snapshot;

    @Autowired
    CenterPlanStateRepository planStates;

    @Autowired
    GetSaturationLevels getSaturationLevels;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    @Test
    @DisplayName("F-PRD-01 조회하는 사이에 새 회차가 저장돼도 앞 회차와 섞이지 않는다")
    void readsOneMoment() {
        scenario.refresh("08:00");

        List<String> planIds = snapshot.read(now -> {
            String before = planStates.findPlan("C1").orElseThrow().planId();
            CompletableFuture.runAsync(() -> scenario.refresh("10:00")).join();
            return List.of(before, planStates.findPlan("C1").orElseThrow().planId());
        });

        assertThat(planIds.get(1)).isEqualTo(planIds.get(0));
        assertThat(planStates.findPlan("C1").orElseThrow().planId()).isNotEqualTo(planIds.get(0));
    }

    @Test
    @DisplayName("PRD_SERVICE_UNAVAILABLE 제한 시간 안에 읽지 못하거나 DB에 닿지 못하면 503으로 답하고, SQL 오류는 그대로 둔다")
    void answersUnavailable() {
        assertUnavailable(() -> snapshot.read(now ->
                jdbc.sql("SELECT 1 FROM pg_sleep(5)").query(Integer.class).single()));
        assertUnavailable(() -> snapshot.read(now -> {
            throw new DataAccessResourceFailureException("연결이 끊김");
        }));
        assertThatThrownBy(() -> snapshot.read(
                        now -> jdbc.sql("SELECT nothing").query(Integer.class).single()))
                .isInstanceOf(BadSqlGrammarException.class);

        assertThat(getSaturationLevels.execute(List.of(S1)).stations()).hasSize(1);
    }

    @Test
    @DisplayName("API-PRD-06 제한 시간을 따로 준 집계는 기본 제한을 넘겨도 답하고, 준 시간을 넘기면 503이다")
    void usesGivenTimeout() {
        int answer = snapshot.read(
                6,
                now -> jdbc.sql("SELECT 1 FROM pg_sleep(2.5)")
                        .query(Integer.class)
                        .single());
        assertThat(answer).isEqualTo(1);
        assertUnavailable(() -> snapshot.read(
                1,
                now -> jdbc.sql("SELECT 1 FROM pg_sleep(5)")
                        .query(Integer.class)
                        .single()));
    }

    private static void assertUnavailable(Runnable query) {
        assertThatThrownBy(query::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(PredictionErrorCode.PRD_SERVICE_UNAVAILABLE));
    }
}
