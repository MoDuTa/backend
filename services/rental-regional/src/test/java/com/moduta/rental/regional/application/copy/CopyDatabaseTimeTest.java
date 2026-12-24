package com.moduta.rental.regional.application.copy;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.stopAt;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.tenantEvent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 두 시간 빠른 때. 저장한 기한은 DB 시각으로 판정한다(디렉터리 설계 4.7). */
@CopyTest
class CopyDatabaseTimeTest {

    private static final MovableClock DATABASE = MovableClock.at("2026-12-24T09:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    CheckDelayedTenantStatus checkDelayedTenantStatus;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    SyncBlockedCopy syncBlockedCopy;

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    BikePort bikePort;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock podClock;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void separateClocks() {
        DATABASE.moveTo(START.toZonedDateTime());
        podClock.advance(Duration.ofHours(2));
    }

    @Test
    @DisplayName("F-RNT-28 7단계 pod의 시계가 빨라도 DB 시각으로 5분이 지나기 전에는 tenant에 묻지 않는다")
    void waitsForDatabase() {
        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "ACTIVE", null));
        applyTenantStatus.execute(tenantEvent("SCHEDULE", 4, 3, "ACTIVE", stopAt(4, "PAUSED", START.plusMinutes(10))));
        when(tenantPort.getStatus(4L))
                .thenReturn(TenantStatusUpdate.fromSource(
                        5L, TenantStatusUpdate.applied(5L, "PAUSED", START, false), null, null));

        checkDelayedTenantStatus.execute();
        verify(tenantPort, never()).getStatus(any());

        DATABASE.advance(Duration.ofMinutes(15));
        checkDelayedTenantStatus.execute();
        verify(tenantPort, times(1)).getStatus(4L);
    }

    @Test
    @DisplayName("F-RNT-28 5단계 중지 알림의 유효 시각은 DB 시각에서 72시간 뒤다")
    void validFromDatabase() {
        fixture.addRental("001-R1", BIKE, "U1", "RIDING");

        applyTenantStatus.execute(tenantEvent("APPLY", 3, 3, "PAUSED", null));

        assertThat(fixture.count("notice_sent WHERE valid_until = '2026-12-27T09:00:00+09:00'"))
                .isOne();
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-07"))
                .extracting(notice -> notice.payload().get("validUntil").asString())
                .containsExactly("2026-12-27T09:00:00+09:00");
    }

    @Test
    @DisplayName("F-RNT-26 5단계 앞서 물은 pod의 시계와 달라도 같은 대상은 DB 시각으로 10분에 한 번만 묻는다")
    void asksByDatabase() {
        when(bikePort.getSnapshots(anyList())).thenReturn(new SnapshotBatch<>(List.of(bike(BIKE, 3, "ACTIVE")), 0));

        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        podClock.advance(Duration.ofHours(1));
        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        verify(bikePort, times(1)).getSnapshots(anyList());

        DATABASE.advance(Duration.ofMinutes(10));
        syncBlockedCopy.execute(SyncBlockedCopyCommand.bike(BIKE));
        verify(bikePort, times(2)).getSnapshots(anyList());
    }

    @Test
    @DisplayName("F-RNT-26 E2 앞서 맡은 pod의 시계와 달라도 끝내지 못한 대조는 DB 시각으로 1시간 뒤에 다시 한다")
    void retriesByDatabase() {
        when(bikePort.listVersions(null)).thenThrow(new IllegalStateException("응답 없음"));

        reconcileCopies.execute();
        podClock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        verify(bikePort, times(1)).listVersions(null);

        DATABASE.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        verify(bikePort, times(2)).listVersions(null);
    }
}
