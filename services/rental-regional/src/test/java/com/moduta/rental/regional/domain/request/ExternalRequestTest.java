package com.moduta.rental.regional.domain.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExternalRequestTest {

    @Test
    @DisplayName("ERD 3.21 해시는 값을 줄바꿈으로 이은 SHA-256 소문자다. 없는 값은 비우고 시각은 UTC로 적는다")
    void hashesByContract() throws Exception {
        OffsetDateTime scannedAt = OffsetDateTime.parse("2026-12-19T10:00:00+09:00");

        String hash = hash("DOCK", null, "001-S1", null, scannedAt);

        byte[] expected = MessageDigest.getInstance("SHA-256")
                .digest("001-000123\nDOCK\n\n001-S1\n\n2026-12-19T01:00:00Z".getBytes(StandardCharsets.UTF_8));
        assertThat(hash).isEqualTo(HexFormat.of().formatHex(expected)).hasSize(64);
    }

    @Test
    @DisplayName("D-RNT-192 부르는 쪽이 DB에 저장하며 반올림한 시각과 시간대만 다른 시각은 같은 내용으로 본다")
    void ignoresRounding() {
        String sent = hash(OffsetDateTime.parse("2026-12-19T10:00:00.123456700+09:00"));

        assertThat(hash(OffsetDateTime.parse("2026-12-19T10:00:00.123457+09:00")))
                .isEqualTo(sent);
        assertThat(hash(OffsetDateTime.parse("2026-12-19T01:00:00.123457Z"))).isEqualTo(sent);
        assertThat(hash(OffsetDateTime.parse("2026-12-19T10:00:00.123456+09:00")))
                .isNotEqualTo(sent);
    }

    private static String hash(Object... contents) {
        return ExternalRequest.of(ExternalRequestType.SCAN, "S1", "001-000123", null, contents)
                .contentHash();
    }
}
