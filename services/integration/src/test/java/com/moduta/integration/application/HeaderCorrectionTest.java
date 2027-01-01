package com.moduta.integration.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class HeaderCorrectionTest {
    @Test
    @org.junit.jupiter.api.DisplayName("F-ITG-03 정정 파일의 필수 헤더와 신고 건수 오류를 구분한다")
    void rejectInvalid() {
        for (String text : new String[] {"", "sourceBikeId", "sourceBikeId,bikeType,devicePublicKey\n1,일반,x"}) {
            assertThat(AssetCsv.validate(
                                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                    "BIKE",
                                    "001",
                                    Set.of(),
                                    0,
                                    true)
                            .problems())
                    .extracting(AssetCsv.Problem::reason)
                    .containsOnly(text.contains("devicePublicKey") ? "COUNT" : "HEADER");
        }
        assertThat(AssetCsv.validate(
                                "beaconId".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                "BEACON",
                                "001",
                                Set.of(),
                                0,
                                true)
                        .problems())
                .extracting(AssetCsv.Problem::reason)
                .containsOnly("COUNT");
    }
}
