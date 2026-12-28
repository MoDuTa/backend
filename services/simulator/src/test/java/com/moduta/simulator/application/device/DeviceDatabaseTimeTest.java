package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.SESSION_END;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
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

/** 저장한 기한을 요청을 받은 pod의 시계가 아니라 DB 시각으로 판정하는지 본다(디렉터리 설계 4.7). */
@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class DeviceDatabaseTimeTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {

        @Bean
        SettableDatabaseTime databaseTime() {
            return new SettableDatabaseTime();
        }
    }

    @Autowired
    AppFixture app;

    @Autowired
    MovableClock podClock;

    @Autowired
    SettableDatabaseTime databaseTime;

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("F-SIM-08 E2 F-SIM-09 E2 pod의 시계가 빠르거나 늦어도 난수 10초와 세션 유효 시간을 DB 시각으로 판정한다")
    void judgesByDatabaseTime(Duration podSkew) {
        moveTo(START, podSkew);
        app.createDevice();

        SignedValue response = app.respondToRent(RENTAL);
        moveTo(START.plusSeconds(10), podSkew);
        assertThat(app.sendPermit(TestRental.permit(response, RENTAL, 0)).getResult())
                .isEqualTo(UnlockWithPermitResult.Outcome.NOT_EXECUTED);

        response = app.sendToken("RENT", RENTAL, 2).getDeviceResponse();
        OffsetDateTime rentedAt = START.plusSeconds(19);
        moveTo(rentedAt, podSkew);
        assertThat(app.sendPermit(TestRental.permit(response, RENTAL, 0)).getResult())
                .isEqualTo(UnlockWithPermitResult.Outcome.OK);

        moveTo(rentedAt.plusSeconds(TestRental.VALID_SECONDS).plusNanos(1000), podSkew);
        assertThat(endSession()).isEqualTo(HandleSessionRequestResult.Outcome.SESSION_EXPIRED);
        moveTo(rentedAt.plusSeconds(TestRental.VALID_SECONDS), podSkew);
        assertThat(endSession()).isEqualTo(HandleSessionRequestResult.Outcome.OK);
    }

    private HandleSessionRequestResult.Outcome endSession() {
        return app.request(SESSION_END, RENTAL, proof(SESSION_KEY, SESSION_END, RENTAL, 1))
                .getResult();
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
