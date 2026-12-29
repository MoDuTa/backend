package com.moduta.prediction.application.collect;

import static com.moduta.prediction.PredictionTestConfig.START;
import static com.moduta.prediction.PredictionTestConfig.TENANT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.domain.usage.UsageEvent;
import com.moduta.prediction.domain.usage.UsageType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class RecordUsageTest {

    @Autowired
    RecordUsage recordUsage;

    @Autowired
    Rows rows;

    @Test
    @DisplayName("F-PRD-03 2·3단계 대여 번호 하나에 대여와 반납을 한 건씩 남기고, 다시 받은 것은 처음 값을 둔다")
    void recordsOncePerType() {
        recordUsage.execute(usage(UsageType.RETURN, "001-S2", 20));
        recordUsage.execute(usage(UsageType.RENT, "001-S1", 0));

        recordUsage.execute(usage(UsageType.RENT, "001-S9", 5));
        recordUsage.execute(usage(UsageType.RETURN, "001-S9", 25));

        assertThat(rows.texts("SELECT usage_type || ':' || station_id FROM usage_event ORDER BY usage_type"))
                .containsExactly("RENT:001-S1", "RETURN:001-S2");
    }

    @RepeatedTest(5)
    @DisplayName("F-PRD-03 2단계 두 pod가 같은 대여를 함께 받아도 한 번만 센다")
    void recordsOnceTogether() {
        var outcomes = ConcurrentCalls.twice(() -> {
            recordUsage.execute(usage(UsageType.RENT, "001-S1", 0));
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rows.count("usage_event")).isOne();
    }

    private static UsageEvent usage(UsageType type, String stationId, int minutes) {
        return UsageEvent.of(TENANT, "001-R1", type, stationId, START.plusMinutes(minutes));
    }
}
