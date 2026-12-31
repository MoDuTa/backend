package com.moduta.integration.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class HeaderCorrectionTest {
    @Test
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
                    .isNotEmpty();
        }
        assertThat(AssetCsv.validate(
                                "beaconId".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                "BEACON",
                                "001",
                                Set.of(),
                                0,
                                true)
                        .problems())
                .isNotEmpty();
    }
}
