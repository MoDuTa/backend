package com.moduta.rental.regional.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.regional.domain.copy.OperatingStations.Station;
import com.moduta.rental.regional.domain.device.Position;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 위도 0.00045도는 약 50.04m, 위도 37.5665도에서 경도 0.00056도는 약 49.4m다. */
class OperatingStationsTest {

    private static final Station S1 = station("001-S1", "37.5665", "126.978");

    @ParameterizedTest
    @CsvSource({
        "37.5665, 126.978, true",
        "37.5669495, 126.978, true",
        "37.5660505, 126.978, true",
        "37.5669505, 126.978, false",
        "37.5660495, 126.978, false",
        "37.5665, 126.97856, true",
        "37.5665, 126.97858, false",
        "37.5665, 126.97744, true",
        "37.5665, 126.97742, false"
    })
    @DisplayName("F-RNT-20 5·6단계, D-RNT-249 대여소에서 50m 안이면 그 대여소의 건이고 넘으면 아니다")
    void limitsDistance(String latitude, String longitude, boolean isNear) {
        OperatingStations stations = new OperatingStations(List.of(S1));

        assertThat(stations.findNearest(position(latitude, longitude)).isPresent())
                .isEqualTo(isNear);
    }

    @Test
    @DisplayName("F-RNT-20 5·6단계, D-RNT-249 50m 안에 대여소가 여럿이면 가장 가까운 한 곳, 거리가 같으면 번호가 앞선 곳이다")
    void picksNearest() {
        Station near = station("001-S3", "37.5667", "126.978");
        Station twin = station("001-S2", "37.5667", "126.978");

        assertThat(new OperatingStations(List.of(S1, near)).findNearest(position("37.56665", "126.978")))
                .contains("001-S3");
        assertThat(new OperatingStations(List.of(S1, near)).findNearest(position("37.56655", "126.978")))
                .contains("001-S1");
        assertThat(new OperatingStations(List.of(near, twin)).findNearest(position("37.5667", "126.978")))
                .contains("001-S2");
        assertThat(new OperatingStations(List.of()).findNearest(position("37.5667", "126.978")))
                .isEmpty();
    }

    private static Station station(String stationId, String latitude, String longitude) {
        return new Station(stationId, position(latitude, longitude));
    }

    private static Position position(String latitude, String longitude) {
        return new Position(new BigDecimal(latitude), new BigDecimal(longitude));
    }
}
