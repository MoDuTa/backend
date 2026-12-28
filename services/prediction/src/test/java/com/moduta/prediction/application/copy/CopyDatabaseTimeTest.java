package com.moduta.prediction.application.copy;

import static com.moduta.prediction.PredictionTestConfig.START;
import static com.moduta.prediction.PredictionTestConfig.tenant;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.TenantPort;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 두 시간 빠른 때. 저장한 기한은 DB 시각으로 판정한다(디렉터리 설계 4.7). */
@PredictionTest
class CopyDatabaseTimeTest {

    private static final MovableClock DATABASE = MovableClock.at("2026-12-29T09:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    ReconcileCopies reconcileCopies;

    @Autowired
    StationPort stationPort;

    @Autowired
    TenantPort tenantPort;

    @Autowired
    MovableClock podClock;

    @Test
    @DisplayName("F-PRD-07 E1 앞서 맡은 pod의 시계와 달라도 끝내지 못한 대조는 DB 시각으로 1시간 뒤에 다시 한다")
    void retriesByDatabase() {
        DATABASE.moveTo(START.toZonedDateTime());
        podClock.advance(Duration.ofHours(2));
        when(tenantPort.getStatus()).thenReturn(tenant(3, "ACTIVE"));
        when(stationPort.listVersions(null)).thenThrow(new IllegalStateException("응답 없음"));

        reconcileCopies.execute();
        podClock.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        verify(stationPort, times(1)).listVersions(null);

        DATABASE.advance(Duration.ofHours(1));
        reconcileCopies.execute();
        verify(stationPort, times(2)).listVersions(null);
    }
}
