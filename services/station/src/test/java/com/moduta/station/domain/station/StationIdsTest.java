package com.moduta.station.domain.station;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 지점 번호의 지역과 형식. */
class StationIdsTest {
    @Test
    @DisplayName("F-STN-02 E1 소속 지자체의 소문자 UUIDv7만 조회·변경에 사용한다")
    void onlyLocalStationIdsAreAccepted() {
        String stationId = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
        assertThat(StationIds.isLocal(stationId, "001")).isTrue();
        assertThat(StationIds.isLocal(stationId, "002")).isFalse();
        assertThat(StationIds.isLocal(stationId.replace("7fa4", "4fa4"), "001")).isFalse();
        assertThat(StationIds.isLocal(stationId.replace("a501", "c501"), "001")).isFalse();
        assertThat(StationIds.isLocal(stationId.replace("1da0", "1DA0"), "001")).isFalse();
        assertThat(StationIds.isLocal("001-", "001")).isFalse();
    }
}
