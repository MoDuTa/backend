package com.moduta.prediction.application.copy;

import static com.moduta.prediction.PredictionTestConfig.STATION;
import static com.moduta.prediction.PredictionTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class ApplyStationChangeTest {

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    Rows rows;

    @Test
    @DisplayName("F-PRD-04 1단계 더 큰 버전이면 이름과 변경 적용 시각까지 바꾸고, 담당 센터와 공개 자료 번호는 그대로 둔다(ERD 3.1)")
    void appliesNewer() {
        assertThat(applyStationChange.execute(station(STATION, 1, "WAIT_INSTALL")))
                .isTrue();
        rows.run("UPDATE station_copy SET center_id = 'C1', station_no = '102'");

        assertThat(applyStationChange.execute(station(STATION, 3, "OPERATING"))).isTrue();

        assertThat(rows.row("SELECT * FROM station_copy"))
                .containsEntry("station_version", 3L)
                .containsEntry("station_name", "대여소 3")
                .containsEntry("status", "OPERATING")
                .containsEntry("rack_count", 12)
                .containsEntry("latitude", new BigDecimal("37.5665000"))
                .containsEntry("center_id", "C1")
                .containsEntry("station_no", "102");
        assertThat(rows.count("station_copy WHERE changed_at = '2026-12-29T09:03:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("F-PRD-04 E1 이미 반영한 버전 이하면 무시한다. 행을 다시 쓰지 않아 기준정보 파일을 또 만들지 않는다")
    void ignoresOld() {
        applyStationChange.execute(station(STATION, 3, "OPERATING"));
        Object updatedAt = rows.row("SELECT updated_at FROM station_copy").get("updated_at");

        assertThat(applyStationChange.execute(station(STATION, 3, "PAUSED"))).isFalse();
        assertThat(applyStationChange.execute(station(STATION, 2, "CLOSED"))).isFalse();

        assertThat(rows.row("SELECT * FROM station_copy"))
                .containsEntry("status", "OPERATING")
                .containsEntry("updated_at", updatedAt);
    }

    @RepeatedTest(10)
    @DisplayName("F-PRD-04 1단계 보통 토픽과 대량 토픽의 변경을 함께 받아도 큰 버전만 남는다")
    void keepsNewerTogether() {
        var outcomes = ConcurrentCalls.together(
                () -> applyStationChange.execute(station(STATION, 2, "OPERATING")),
                () -> applyStationChange.execute(station(STATION, 1, "WAIT_INSTALL")));

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rows.row("SELECT * FROM station_copy")).containsEntry("station_version", 2L);
    }
}
