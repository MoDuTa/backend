package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.policy;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class SyncBlockedCopyTest {

    @Autowired
    SyncBlockedCopy syncBlockedCopy;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    BikePort bikePort;

    @Autowired
    StationPort stationPort;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    MovableClock clock;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("F-RNT-26 5단계 막은 자전거 한 대만 원본에 물어 맞추고, 같은 대상은 10분에 한 번만 묻는다")
    void syncsBike() {
        when(bikePort.getSnapshots(List.of(BIKE))).thenReturn(new SnapshotBatch<>(List.of(bike(BIKE, 3, "ACTIVE")), 0));

        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        assertThat(fixture.row("SELECT * FROM bike_copy")).containsEntry("bike_version", 3L);
        assertThat(fixture.count("bike_usage")).isOne();

        clock.advance(Duration.ofMinutes(10).minusSeconds(1));
        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        verify(bikePort, times(1)).getSnapshots(anyList());

        clock.advance(Duration.ofSeconds(1));
        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        verify(bikePort, times(2)).getSnapshots(anyList());
    }

    @Test
    @DisplayName("F-RNT-26 5단계 대여소는 번호로, 사본에 없는 비콘은 비콘 번호로 물어 같은 버전이어도 비콘을 다시 붙인다")
    void syncsStation() {
        applyStationChange.execute(station(STATION, 7, "OPERATING"), false);
        when(stationPort.findByBeacon("001-B1")).thenReturn(List.of(station(STATION, 7, "OPERATING", "001-B1")));
        when(stationPort.getSnapshots(List.of("001-S2")))
                .thenReturn(new SnapshotBatch<>(List.of(station("001-S2", 1, "OPERATING")), 0));

        syncBlockedCopy.execute(SyncBlockedCopyCommand.beacon("001-B1"));
        syncBlockedCopy.execute(SyncBlockedCopyCommand.station("001-S2"));

        assertThat(fixture.row("SELECT * FROM station_beacon_copy")).containsEntry("station_id", STATION);
        assertThat(fixture.count("station_copy")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-26 5단계 정책은 전체를 받아 바꾼다")
    void syncsPolicy() {
        when(policyPort.getSnapshot())
                .thenReturn(new PolicySnapshot(4, policy("P1", 4, "2026-12-01T00:00:00+09:00", 100), List.of()));

        syncBlockedCopy.execute(SyncBlockedCopyCommand.policy());

        assertThat(fixture.row("SELECT * FROM policy_sync")).containsEntry("last_change_seq", 4L);
    }

    @Test
    @DisplayName("F-RNT-26 5단계 원본이 응답하지 않아도 부른 쪽에 실패를 돌려주지 않고 사본을 그대로 둔다")
    void keepsCopyWithoutAnswer() {
        when(bikePort.getSnapshots(anyList())).thenThrow(new IllegalStateException("응답 없음"));

        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));

        assertThat(fixture.count("bike_copy")).isZero();
        assertThat(fixture.count("copy_sync_request")).isOne();
    }

    @RepeatedTest(5)
    @DisplayName("ERD 3.31 같은 대상을 두 pod에서 함께 물어도 원본에는 한 번만 묻는다")
    void asksOnce() {
        when(bikePort.getSnapshots(anyList())).thenReturn(new SnapshotBatch<>(List.of(bike(BIKE, 3, "ACTIVE")), 0));

        var outcomes = ConcurrentCalls.twice(() -> {
            syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        verify(bikePort, times(1)).getSnapshots(anyList());
    }
}
