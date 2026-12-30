package com.moduta.rental.regional.domain.lock;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.regional.domain.copy.BeaconStation;
import com.moduta.rental.regional.domain.device.LockRecord;
import com.moduta.rental.regional.domain.device.LockRecord.Fix;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import java.math.BigDecimal;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReturnVerdictTest {

    private static final BeaconId OWN = new BeaconId("001", "001-B017");
    private static final BeaconId OTHER = new BeaconId("002", "002-B001");
    /** 위도 0.001도는 약 111m다 */
    private static final Position STATION_POSITION = position("37.5665");

    private static final BeaconStation OPERATING = new BeaconStation("001-S2", "OPERATING", STATION_POSITION);

    @Test
    @DisplayName("R-RNT-09 비콘이 없으면 비콘 없음, 다른 지자체 비콘만 있으면 다른 지자체다")
    void needsOwnBeacon() {
        assertThat(ReturnVerdict.of(lock(null, null), null, null).denyReason()).isEqualTo(DenyReason.NO_BEACON);
        assertThat(ReturnVerdict.of(lock(null, OTHER), null, null).denyReason()).isEqualTo(DenyReason.OTHER_TENANT);
        assertThat(ReturnVerdict.of(lock(OTHER, null), null, null).denyReason()).isEqualTo(DenyReason.OTHER_TENANT);
    }

    @Test
    @DisplayName("R-RNT-09 다른 지자체 비콘이 함께 있어도 자기 비콘으로 판정하고, 앞에서 걸린 것을 사유로 한다")
    void picksFirstReason() {
        LockRecord far = lock(OWN, OTHER, fix("37.5865", "8"), fix("37.5865", "8"), fix("37.5865", "8"));

        assertThat(ReturnVerdict.of(far, OWN.beaconId(), null).denyReason()).isEqualTo(DenyReason.BEACON_UNKNOWN);
        assertThat(ReturnVerdict.of(far, OWN.beaconId(), new BeaconStation("001-S2", "PAUSED", STATION_POSITION))
                        .denyReason())
                .isEqualTo(DenyReason.STATION_CLOSED);
        assertThat(ReturnVerdict.of(far, OWN.beaconId(), OPERATING).denyReason())
                .isEqualTo(DenyReason.GPS_TOO_FAR);
    }

    @Test
    @DisplayName("R-RNT-09 위치 하나가 튀어도 가운데 위치로 판정한다")
    void usesMedian() {
        ReturnVerdict verdict = ReturnVerdict.of(
                lock(OWN, null, fix("37.5665", "8"), fix("37.9", "8"), fix("37.5666", "8")), OWN.beaconId(), OPERATING);

        assertThat(verdict.isReturnable()).isTrue();
        assertThat(verdict.distanceM()).isBetween(11, 12);
        assertThat(verdict.isGpsShort()).isFalse();
    }

    @Test
    @DisplayName("F-RNT-03 E3 100m까지는 반납이고 넘으면 거리 초과다")
    void limitsDistance() {
        Fix near = fix("37.5673993", "50");
        Fix far = fix("37.5674020", "50");

        assertThat(ReturnVerdict.of(lock(OWN, null, near, near, near), OWN.beaconId(), OPERATING)
                        .isReturnable())
                .isTrue();
        assertThat(ReturnVerdict.of(lock(OWN, null, far, far, far), OWN.beaconId(), OPERATING)
                        .denyReason())
                .isEqualTo(DenyReason.GPS_TOO_FAR);
    }

    @Test
    @DisplayName("F-RNT-03 E6 수평 오차가 50m 이하인 위치가 3개보다 적으면 GPS를 보지 않는다")
    void skipsShortGps() {
        ReturnVerdict verdict = ReturnVerdict.of(
                lock(OWN, null, fix("37.9", "8"), fix("37.9", "8"), fix("37.9", "50.1")), OWN.beaconId(), OPERATING);

        assertThat(verdict.isReturnable()).isTrue();
        assertThat(verdict.isGpsShort()).isTrue();
        assertThat(verdict.position().usableCount()).isEqualTo(2);
        assertThat(verdict.distanceM()).isNull();
    }

    private static LockRecord lock(@Nullable BeaconId beacon, @Nullable BeaconId otherBeacon, Fix... fixes) {
        return new LockRecord(true, false, beacon, otherBeacon, Arrays.asList(fixes));
    }

    private static Fix fix(String latitude, String errorM) {
        return new Fix(position(latitude), new BigDecimal(errorM));
    }

    private static Position position(String latitude) {
        return new Position(new BigDecimal(latitude), new BigDecimal("126.978"));
    }
}
