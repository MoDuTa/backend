package com.moduta.prediction.application.collect;

import static com.moduta.prediction.PredictionTestConfig.START;
import static com.moduta.prediction.PredictionTestConfig.STATION;
import static com.moduta.prediction.PredictionTestConfig.TENANT;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.domain.stock.StockChange;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PredictionTest
class RecordStockChangeTest {

    @Autowired
    RecordStockChange recordStockChange;

    @Autowired
    Rows rows;

    @Test
    @DisplayName("F-PRD-03 1단계 차수마다 기록을 남기고 최신 재고는 가장 큰 차수로 둔다")
    void keepsLatest() {
        recordStockChange.execute(change(1, 5, false));
        recordStockChange.execute(change(2, 4, false));

        assertThat(history()).containsExactly("1:5", "2:4");
        assertThat(rows.row("SELECT * FROM station_stock"))
                .containsEntry("stock_seq", 2L)
                .containsEntry("stock_count", 4);
        assertThat(rows.count("station_stock WHERE changed_at = '2026-12-29T09:02:00+09:00'"))
                .isOne();
    }

    @Test
    @DisplayName("F-PRD-03 1단계 늦게 온 작은 차수는 기록만 하고 최신 재고를 되돌리지 않는다")
    void recordsLateChange() {
        recordStockChange.execute(change(3, 7, false));

        recordStockChange.execute(change(2, 1, false));
        recordStockChange.execute(change(1, 2, true));

        assertThat(history()).containsExactly("1:2", "2:1", "3:7");
        assertThat(latest()).isEqualTo("3:7");
    }

    @Test
    @DisplayName("F-PRD-03 1단계 같은 차수는 표시가 없으면 버리고, 다시 보내기 표시가 있으면 받은 재고로 맞춘다(Rent D-RNT-155)")
    void correctsByResend() {
        recordStockChange.execute(change(1, 5, false));

        recordStockChange.execute(change(1, 9, false));
        assertThat(history()).containsExactly("1:5");
        assertThat(latest()).isEqualTo("1:5");

        recordStockChange.execute(change(1, 6, true));
        recordStockChange.execute(change(1, 6, true));
        assertThat(history()).containsExactly("1:6");
        assertThat(latest()).isEqualTo("1:6");
    }

    @Test
    @DisplayName("F-PRD-03 1단계 놓친 차수는 다시 보내기로 채운다")
    void fillsByResend() {
        recordStockChange.execute(change(1, 5, false));

        recordStockChange.execute(change(4, 8, true));

        assertThat(history()).containsExactly("1:5", "4:8");
        assertThat(latest()).isEqualTo("4:8");
    }

    @Test
    @DisplayName("F-PRD-03 E1 대여소 사본에 없는 대여소도 기록을 남긴다")
    void recordsUnknownStation() {
        assertThat(rows.count("station_copy")).isZero();

        recordStockChange.execute(change(1, 5, false));

        assertThat(rows.count("stock_history")).isOne();
        assertThat(rows.count("station_stock")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-PRD-03 1단계 두 pod가 같은 대여소의 두 차수를 함께 받아도 큰 차수가 최신 재고로 남는다")
    void keepsLatestTogether() {
        var outcomes = ConcurrentCalls.together(
                () -> {
                    recordStockChange.execute(change(2, 4, false));
                    return true;
                },
                () -> {
                    recordStockChange.execute(change(1, 5, false));
                    return true;
                });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(history()).containsExactly("1:5", "2:4");
        assertThat(latest()).isEqualTo("2:4");
    }

    private static StockChange change(long seq, int count, boolean isResend) {
        return StockChange.of(TENANT, STATION, count, seq, START.plusMinutes(seq), isResend);
    }

    private List<String> history() {
        return rows.texts("SELECT stock_seq || ':' || stock_count FROM stock_history ORDER BY stock_seq");
    }

    private String latest() {
        return rows.texts("SELECT stock_seq || ':' || stock_count FROM station_stock")
                .getFirst();
    }
}
