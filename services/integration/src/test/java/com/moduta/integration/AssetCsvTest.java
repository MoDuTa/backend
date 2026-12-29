package com.moduta.integration;

import static org.assertj.core.api.Assertions.*;

import com.moduta.integration.application.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;

class AssetCsvTest {
    static final Set<String> AREAS = Set.of("001:11110:1111010100", "002:30170:3017010100");

    private AssetCsv.Report read(String csv, String kind, int count) {
        return AssetCsv.validate(csv.getBytes(StandardCharsets.UTF_8), kind, "001", AREAS, count);
    }

    @Test
    @DisplayName("공개 자료 보완 전에는 일부 후보도 제출하지 않고 참고 자료와 기등록 건은 제외한다")
    void convert() {
        var complete = new PublicStations.Input(
                "1100000000",
                "SEOUL",
                Map.of(
                        "stationId",
                        "0012",
                        "stationName",
                        "역, \"앞\"",
                        "stationLatitude",
                        "37",
                        "stationLongitude",
                        "127"),
                Map.of("address", "서울", "districtCode", "11110", "adminDongCode", "1111010100", "rackCount", "20"),
                false);
        var valid = PublicStations.convert("001", List.of(complete), AREAS, Map.of());
        assertThat(read(valid.csv(), "STATION", 1).rows().getFirst().key()).isEqualTo("0012");
        var missing = new PublicStations.Input(
                "1100000000", "NATIONAL", Map.of("rntstnId", "02", "bcyclTpkctNocs", "20"), Map.of(), false);
        var result = PublicStations.convert("001", List.of(complete, missing), AREAS, Map.of());
        assertThat(result.csv()).isEmpty();
        assertThat(result.decisions().getLast().issues()).contains("rackCount");
        assertThat(PublicStations.convert("001", List.of(complete), AREAS, Map.of("0012", "registered"))
                        .csv())
                .isEmpty();
        assertThat(PublicStations.convert("002", List.of(complete), AREAS, Map.of())
                        .csv())
                .isEmpty();
    }

    @Test
    @DisplayName("번호 앞자리·BOM·열 순서·길이 경계와 공개키 중복")
    void bikes() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        String header = "\uFEFFbikeType,devicePublicKey,sourceBikeId\r\n";
        String row = " 일반 ," + key + ",00" + "가".repeat(682);
        var parsed = read(header + row, "BIKE", 1);
        assertThat(parsed.rows().getFirst().values()).containsEntry("bikeType", "일반형");
        assertThat(read(header + row + "a", "BIKE", 1).rows()).isEmpty();
        assertThat(read(header + row + "\r\n전기," + key + ",2", "BIKE", 2).rows())
                .isEmpty();
    }

    @Test
    @DisplayName("타 지역·잘못된 인코딩·개인키·따옴표·중복 열을 거절한다")
    void fail() {
        for (String csv : List.of(
                "beaconId\n002-B1",
                "beaconId,private_key\n001-B,secret",
                "beaconId\n\"001-B",
                "beaconId,beaconId\n001-B,001-C",
                "beaconId\n001-\0B"))
            assertThat(read(csv, "BEACON", 1).problems()).isNotEmpty();
        assertThat(AssetCsv.validate(new byte[] {(byte) 255}, "BIKE", "001", AREAS, 1)
                        .problems())
                .isNotEmpty();
    }
}
