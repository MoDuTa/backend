package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** 요청 기록을 지울 때 세션의 만료를 pod의 시계가 아니라 DB 시각으로 판정하는지 본다(디렉터리 설계 4.7). */
@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class SessionRequestDatabaseTimeTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        SettableDatabaseTime databaseTime() {
            return new SettableDatabaseTime();
        }
    }

    @Autowired
    DeleteExpiredRecords deleteExpiredRecords;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    MovableClock podClock;

    @Autowired
    SettableDatabaseTime databaseTime;

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("ERD 6장 D-SIM-27 pod의 시계가 빠르거나 늦어도 요청 기록은 DB 시각으로 세션이 만료된 뒤에 지운다")
    void deletesByDatabaseTime(Duration podSkew) {
        OffsetDateTime expiresAt = START.plusHours(49);
        moveTo(START, podSkew);
        String deviceId = fixture.linked("001-000001");
        fixture.addSession(deviceId, "R1", true, expiresAt);
        fixture.addSessionRequest(deviceId, "R1", START.plusHours(1));

        moveTo(expiresAt, podSkew);
        deleteExpiredRecords.execute();
        assertThat(fixture.count("session_request")).isOne();

        moveTo(expiresAt.plusNanos(1000), podSkew);
        deleteExpiredRecords.execute();
        assertThat(fixture.count("session_request")).isZero();
    }

    private void moveTo(OffsetDateTime time, Duration podSkew) {
        databaseTime.now = time.toInstant();
        podClock.moveTo(time.plus(podSkew).toZonedDateTime());
    }

    static final class SettableDatabaseTime implements DatabaseTime {

        private volatile Instant now = START.toInstant();

        @Override
        public Instant now() {
            return now;
        }
    }
}
