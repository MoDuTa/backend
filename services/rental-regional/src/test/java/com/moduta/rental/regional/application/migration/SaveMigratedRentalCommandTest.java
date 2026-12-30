package com.moduta.rental.regional.application.migration;

import static com.moduta.rental.regional.application.migration.MigrationTestData.command;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SaveMigratedRentalCommandTest {

    @Test
    @DisplayName("ERD 3.34 해시는 적힌 순서의 값을 줄바꿈으로 이은 SHA-256이고 반영 요청 번호는 넣지 않는다")
    void hashesByContract() throws Exception {
        String text = """
                0193d4e7-1da0-7fa4-a501-f4c7b1632040
                SEOUL_BIKE
                R-1
                001-000001
                001-S1
                001-S2
                2025-11-02T00:00:00Z
                2025-11-02T00:40:00Z
                RETURNED

                """;
        byte[] expected = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));

        assertThat(command("Q1", "R-1", null).contentHash())
                .isEqualTo(HexFormat.of().formatHex(expected))
                .isEqualTo(command("Q2", "R-1", null).contentHash())
                .isNotEqualTo(command("Q1", "R-1", 0).contentHash());
    }
}
