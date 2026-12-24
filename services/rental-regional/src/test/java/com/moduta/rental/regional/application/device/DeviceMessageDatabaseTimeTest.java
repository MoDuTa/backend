package com.moduta.rental.regional.application.device;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.device.TestDevice.TestEvent;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 두 시간 빠른 때. 키의 만료와 받은 시각은 DB 시각으로 정한다(디렉터리 설계 4.7). */
@CopyTest
class DeviceMessageDatabaseTimeTest {

    private static final long HOUR = 3_600_000;
    private static final MovableClock DATABASE = MovableClock.at("2026-12-24T09:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    ReceiveDeviceEvents receiveDeviceEvents;

    @Autowired
    ApplyBikeChange applyBikeChange;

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
    @DisplayName("D-RNT-146 pod의 시계가 빨라도 이전 키는 DB 시각으로 만료될 때까지 받고, 기준점도 DB 시각으로 정한다")
    void usesDatabaseTime() {
        TestDevice replaced = TestDevice.on(BIKE);
        applyBikeChange.execute(TestDevice.on(BIKE).assetReplacing(replaced, START.plusHours(1), 1));

        receiveDeviceEvents.execute(replaced.eventReport(3, HOUR, TestEvent.lockWithoutRental(1, 3, HOUR)));
        assertThat(fixture.count("device_boot_anchor WHERE boot_to = '2026-12-24T08:00:00+09:00'"))
                .isOne();

        DATABASE.advance(Duration.ofHours(1));
        assertThatThrownBy(() -> receiveDeviceEvents.execute(
                        replaced.eventReport(3, 2 * HOUR, TestEvent.lockWithoutRental(2, 3, HOUR))))
                .isInstanceOf(BusinessException.class);
        assertThat(fixture.count("device_event")).isOne();
    }
}
