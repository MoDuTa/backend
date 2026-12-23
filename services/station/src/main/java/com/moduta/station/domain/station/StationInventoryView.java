package com.moduta.station.domain.station;

import com.moduta.station.domain.station.AdminStationReadRepository.Inventory;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 실제 0대와 확인할 수 없는 수량을 구분한다. */
public record StationInventoryView(
        String status,
        @Nullable Integer availableCount,
        @Nullable OffsetDateTime stockChangedAt,
        @Nullable OffsetDateTime appliedAt) {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    public static StationInventoryView from(String stationStatus, @Nullable Inventory snapshot) {
        if ("CLOSED".equals(stationStatus)) {
            return new StationInventoryView("CLOSED", null, null, null);
        }
        if (snapshot == null) {
            return new StationInventoryView("READ_FAILED", null, null, null);
        }
        OffsetDateTime applied = snapshot.appliedAt().withOffsetSameInstant(KST);
        if (snapshot.delayed()) {
            return new StationInventoryView("DELAYED", null, null, applied);
        }
        if (snapshot.stockRevision() == null) {
            return new StationInventoryView("INITIAL", 0, null, applied);
        }
        OffsetDateTime changed = java.util.Objects.requireNonNull(snapshot.stockChangedAt());
        return new StationInventoryView(
                "CURRENT", snapshot.availableCount(), changed.withOffsetSameInstant(KST), applied);
    }
}
