package com.moduta.simulator.application.device;

import static com.moduta.simulator.application.device.AppFixture.RENTAL;
import static com.moduta.simulator.application.device.AppFixture.proof;
import static com.moduta.simulator.application.device.DeviceTestConfig.ROOT;
import static com.moduta.simulator.application.device.DeviceTestConfig.START;
import static com.moduta.simulator.domain.device.SessionRequestType.SESSION_END;
import static com.moduta.simulator.domain.device.TestRental.SESSION_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.dto.HandleSessionRequestResult;
import com.moduta.simulator.application.device.dto.ListDevicesCommand;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.UnlockWithPermitResult;
import com.moduta.simulator.domain.device.BikeOperation;
import com.moduta.simulator.domain.device.Destination;
import com.moduta.simulator.domain.device.DestinationType;
import com.moduta.simulator.domain.device.PlaceType;
import com.moduta.simulator.domain.device.SignedValue;
import com.moduta.simulator.domain.device.TestRental;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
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
    OperateBike operateBike;

    @Autowired
    PlaceTenantBikes placeTenantBikes;

    @Autowired
    PlaceBikes placeBikes;

    @Autowired
    ListDevices listDevices;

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

    @ParameterizedTest
    @ValueSource(strings = {"PT10M", "PT-10M"})
    @DisplayName("F-SIM-02 F-SIM-05 pod의 시계가 빠르거나 늦어도 이동을 마쳤는지와 멈춘 시각을 DB 시각으로 정한다")
    void judgesArrivalByDatabaseTime(Duration podSkew) {
        moveTo(START, podSkew);
        app.devices().changeStation("001-S1", 1, 1, "OPERATING");
        app.devices().linked("001-000001");
        operateBike.execute(OperateBikeCommand.builder()
                .operatorId(ROOT)
                .bikeNo("001-000001")
                .operation(BikeOperation.MOVE)
                .destination(new Destination(DestinationType.STATION, "001-S1", null, null))
                .travelSeconds(60)
                .build());
        String waiting = app.devices().linked("001-000002");

        moveTo(START.plusSeconds(59), podSkew);
        assertThat(locationType("001-000001")).isEqualTo("MOVING");
        moveTo(START.plusSeconds(60), podSkew);
        assertThat(locationType("001-000001")).isEqualTo("STATION");
        assertThat(placeTenantBikes.execute(ROOT, "001").getPlacedCount()).isZero();

        app.devices().changeStation("001-S1", 2, 2, "OPERATING");
        assertThat(placeTenantBikes.execute(ROOT, "001").getPlacedCount()).isOne();
        assertThat(stoppedAt(waiting)).isEqualTo(START.plusSeconds(60).toInstant());

        moveTo(START.plusSeconds(90), podSkew);
        placeBikes.execute(PlaceBikesCommand.builder()
                .operatorId(ROOT)
                .bikeNos(List.of("001-000002"))
                .placeType(PlaceType.CENTER)
                .build());
        assertThat(stoppedAt(waiting)).isEqualTo(START.plusSeconds(90).toInstant());
    }

    private String locationType(String bikeNo) {
        return listDevices
                .execute(ListDevicesCommand.builder().bikeNo(bikeNo).size(1).build())
                .items()
                .getFirst()
                .getLocationType();
    }

    private Instant stoppedAt(String deviceId) {
        return ((Timestamp) app.devices().location(deviceId).get("stopped_at")).toInstant();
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
