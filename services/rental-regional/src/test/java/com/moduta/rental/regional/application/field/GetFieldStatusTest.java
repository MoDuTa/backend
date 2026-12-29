package com.moduta.rental.regional.application.field;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bike;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.bikeWithoutKey;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.station;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.copy.ApplyBikeChange;
import com.moduta.rental.regional.application.copy.ApplyStationChange;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.field.dto.GetFieldStatusResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.field.OutsideTarget;
import com.moduta.rental.regional.domain.field.StationAvailability;
import com.moduta.rental.regional.domain.field.StationTarget;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@CopyTest
class GetFieldStatusTest {

    @Autowired
    GetFieldStatus getFieldStatus;

    @Autowired
    ApplyBikeChange applyBikeChange;

    @Autowired
    ApplyStationChange applyStationChange;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    CopyFixture fixture;

    @BeforeEach
    void register() {
        applyStationChange.execute(station(STATION, 1, "OPERATING"), false);
        applyStationChange.execute(station("001-S2", 1, "PAUSED"), false);
        applyStationChange.execute(station("001-S3", 1, "OPERATING"), false);
    }

    @Test
    @DisplayName("F-RNT-31 대여소마다 지금 빌릴 수 있는 자전거를 센다. 일시 중지 대여소도 세고, 한 대도 없으면 0이다")
    void countsAvailable() {
        idle("001-000001", STATION, "ACTIVE");
        idle("001-000002", STATION, "ACTIVE");
        idle("001-000003", "001-S2", "ACTIVE");
        // 빌릴 수 없는 자전거: 점검, 단말 확인 필요, 공개키 없음, 반영 전 사용 제한, 대기 아님
        idle("001-000004", STATION, "INSPECTION");
        idle("001-000005", STATION, "DEVICE_CHECK");
        applyBikeChange.execute(bikeWithoutKey("001-000006", 1, "ACTIVE"));
        FieldSetup.place(fixture.jdbc(), "001-000006", "IDLE", STATION);
        idle("001-000007", STATION, "ACTIVE");
        fixture.restrict("001-000007", "LTE_FAULT", null, 1);
        applyBikeChange.execute(bike("001-000008", 1, "ACTIVE"));

        GetFieldStatusResult result = getFieldStatus.execute();

        assertThat(result.baseAt()).isEqualTo(START);
        assertThat(result.stations())
                .containsExactly(
                        new StationAvailability(STATION, 2),
                        new StationAvailability("001-S2", 1),
                        new StationAvailability("001-S3", 0));
    }

    @Test
    @DisplayName("F-RNT-31 대여소의 회수 대상은 점검이 걸린 대기 자전거와 자동 분실된 자전거다. LTE 이상과 장기 미회수는 뺀다")
    void findsStationTargets() {
        idle("001-000001", STATION, "INSPECTION");
        idle("001-000002", STATION, "ACTIVE");
        fixture.restrict("001-000002", "FIELD_FAULT", null, 1);
        idle("001-000003", STATION, "DEVICE_CHECK");
        idle("001-000004", STATION, "ACTIVE");
        fixture.restrict("001-000004", "LTE_FAULT", null, 1);
        lost("001-000005", "AUTO", "001-S2", true, false);
        lost("001-000006", "AUTO", "001-S2", true, true);
        lost("001-000007", "NOT_FOUND", "001-S2", true, false);

        assertThat(getFieldStatus.execute().stationTargets())
                .containsExactly(
                        new StationTarget("001-000001", STATION, "INSPECTION"),
                        new StationTarget("001-000002", STATION, "INSPECTION"),
                        new StationTarget("001-000005", "001-S2", "AUTO_LOST"));
    }

    @Test
    @DisplayName("F-RNT-31 대여소 밖의 회수 대상은 위치를 아는 미회수 자전거다. 신호 끊김과 장기 미회수는 뺀다")
    void findsOutsideTargets() {
        lost("001-000001", "NOT_FOUND", null, false, false);
        lost("001-000002", "NOT_FOUND", null, true, false);
        lost("001-000003", "NOT_FOUND", null, false, true);
        lost("001-000004", "NOT_FOUND", null, false, false);
        idle("001-000005", STATION, "ACTIVE");
        for (String bikeNo : new String[] {"001-000001", "001-000002", "001-000003", "001-000005"}) {
            locate(bikeNo);
        }

        assertThat(getFieldStatus.execute().outsideTargets()).singleElement().satisfies(target -> {
            assertThat(target)
                    .usingRecursiveComparison()
                    .ignoringFields("locatedAt")
                    .isEqualTo(new OutsideTarget("001-000001", "LOST", 37.5651, 126.9895, START));
            assertThat(target.locatedAt()).isEqualTo(START.minusMinutes(10));
        });
    }

    @Test
    @DisplayName("F-RNT-31 자동 분실된 뒤 신호가 돌아와 위치를 아는 자전거는 대여소 밖 목록에만 담는다. 위치를 모르거나 신호가 끊겨 있으면 분실 전 대여소에 남긴다")
    void putsBikeInOneList() {
        lost("001-000001", "AUTO", STATION, false, false);
        locate("001-000001");
        lost("001-000002", "AUTO", STATION, false, false);
        lost("001-000003", "AUTO", STATION, true, false);
        locate("001-000003");

        GetFieldStatusResult result = getFieldStatus.execute();

        assertThat(result.outsideTargets()).extracting(OutsideTarget::bikeNo).containsExactly("001-000001");
        assertThat(result.stationTargets())
                .extracting(StationTarget::bikeNo)
                .containsExactly("001-000002", "001-000003");
    }

    @Test
    @DisplayName("F-RNT-31 자료가 없는 지자체도 빈 목록으로 답한다")
    void answersEmpty() {
        fixture.jdbc().sql("DELETE FROM station_copy").update();

        GetFieldStatusResult result = getFieldStatus.execute();

        assertThat(result.stations()).isEmpty();
        assertThat(result.stationTargets()).isEmpty();
        assertThat(result.outsideTargets()).isEmpty();
    }

    @Test
    @DisplayName("F-RNT-31 E1 제한 시간 안에 읽지 못하면 3초가 되기 전에 503으로 답한다")
    void timesOut() throws Exception {
        CountDownLatch isLocked = new CountDownLatch(1);
        CountDownLatch isAnswered = new CountDownLatch(1);
        try (ExecutorService other = Executors.newSingleThreadExecutor()) {
            Future<?> lock = other.submit(() -> transaction.execute(tx -> {
                fixture.jdbc()
                        .sql("LOCK TABLE bike_usage IN ACCESS EXCLUSIVE MODE")
                        .update();
                isLocked.countDown();
                return await(isAnswered);
            }));
            assertThat(isLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Instant startedAt = Instant.now();

            assertThatThrownBy(() -> getFieldStatus.execute())
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(RentalErrorCode.RNT_TEMPORARILY_UNAVAILABLE));
            assertThat(Duration.between(startedAt, Instant.now())).isLessThan(Duration.ofSeconds(3));
            isAnswered.countDown();
            lock.get(5, TimeUnit.SECONDS);
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void locate(String bikeNo) {
        fixture.jdbc().sql("""
                        INSERT INTO bike_last_seen (bike_no, last_latitude, last_longitude, located_at)
                        VALUES (?, 37.5651, 126.9895, ?)
                        """).param(bikeNo).param(START.minusMinutes(10)).update();
    }

    private void idle(String bikeNo, String stationId, String operationStatus) {
        applyBikeChange.execute(bike(bikeNo, 1, operationStatus));
        FieldSetup.place(fixture.jdbc(), bikeNo, "IDLE", stationId);
    }

    private void lost(
            String bikeNo,
            String lostCause,
            @Nullable String preLostStationId,
            boolean isSignalLost,
            boolean isLongUnrecovered) {
        applyBikeChange.execute(bike(bikeNo, 1, "INSPECTION"));
        fixture.jdbc()
                .sql("""
                        UPDATE bike_usage
                        SET usage_status = 'UNRECOVERED', unrecovered_reason = 'LOST', lost_cause = :lostCause,
                            pre_lost_station_id = :stationId, is_signal_lost = :isSignalLost,
                            is_long_unrecovered = :isLong
                        WHERE bike_no = :bikeNo
                        """)
                .param("bikeNo", bikeNo)
                .param("lostCause", lostCause)
                .param("stationId", preLostStationId)
                .param("isSignalLost", isSignalLost)
                .param("isLong", isLongUnrecovered)
                .update();
    }
}
