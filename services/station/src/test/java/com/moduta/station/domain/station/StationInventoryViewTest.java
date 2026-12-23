package com.moduta.station.domain.station;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.station.domain.station.AdminStationReadRepository.Inventory;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. R-STN-02 재고 표시 규칙. */
class StationInventoryViewTest {
    private static final OffsetDateTime APPLIED = OffsetDateTime.parse("2026-12-18T10:02:00+09:00");
    private static final OffsetDateTime CHANGED = APPLIED.minusDays(10);

    @Test
    @DisplayName("F-STN-02 A1 등록 직후 0대와 변경 후 실제 0대를 구분하고, 오래된 변경 시각만으로는 지연으로 보지 않는다")
    void displaysZeroes() {
        var initial = new Inventory("id", 0, null, null, APPLIED, false);
        var current = new Inventory("id", 0, 1L, CHANGED, APPLIED, false);
        assertThat(StationInventoryView.from("WAIT_INSTALL", initial))
                .isEqualTo(new StationInventoryView("INITIAL", 0, null, APPLIED));
        assertThat(StationInventoryView.from("PAUSED", current))
                .isEqualTo(new StationInventoryView("CURRENT", 0, CHANGED, APPLIED));
    }

    @Test
    @DisplayName("F-STN-02 A1 폐쇄한 대여소의 과거 재고 수량과 시각은 모두 숨긴다")
    void hidesClosedInventory() {
        var previous = new Inventory("id", 4, 8L, CHANGED, APPLIED, false);
        assertThat(StationInventoryView.from("CLOSED", previous))
                .isEqualTo(new StationInventoryView("CLOSED", null, null, null));
        assertThat(StationInventoryView.from("CLOSED", null).status()).isEqualTo("CLOSED");
    }

    @Test
    @DisplayName("F-STN-02 E3 재고 지연은 마지막 정상 반영 시각까지만, 조회 실패는 상태만 표시한다")
    void distinguishesMissingFromDelayed() {
        var conflict = new Inventory("id", 1, 9L, CHANGED, APPLIED, true);
        assertThat(StationInventoryView.from("OPERATING", conflict))
                .isEqualTo(new StationInventoryView("DELAYED", null, null, APPLIED));
        assertThat(StationInventoryView.from("OPERATING", null))
                .isEqualTo(new StationInventoryView("READ_FAILED", null, null, null));
    }
}
