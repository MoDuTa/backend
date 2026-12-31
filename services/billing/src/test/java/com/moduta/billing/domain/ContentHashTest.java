package com.moduta.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContentHashTest {

    @Test
    @DisplayName("ERD 3.7 값마다 UTF-8 바이트 수를 앞에 붙이고 없는 값은 -로 이어 SHA-256을 만든다")
    void hashesLengthAndValue() throws Exception {
        String expected = "2:U1" + "8:30일권" + "4:true" + "-" + "27:2026-12-01T00:00:00.123457Z";

        String hash =
                ContentHash.of("U1", "30일권", true, null, OffsetDateTime.parse("2026-12-01T09:00:00.123456500+09:00"));

        assertThat(hash)
                .isEqualTo(HexFormat.of()
                        .formatHex(MessageDigest.getInstance("SHA-256")
                                .digest(expected.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    @DisplayName("F-BIL-23 E1 값 안의 줄바꿈이나 길이 표시, 빈 자리 때문에 다른 내용이 같은 해시가 되지 않는다")
    void separatesValues() {
        assertThat(ContentHash.of("A\nB")).isNotEqualTo(ContentHash.of("A", "B"));
        assertThat(ContentHash.of("A\nB", "C")).isNotEqualTo(ContentHash.of("A", "B\nC"));
        assertThat(ContentHash.of("A1:B")).isNotEqualTo(ContentHash.of("A", "B"));
        assertThat(ContentHash.of("A", null)).isNotEqualTo(ContentHash.of(null, "A"));
        assertThat(ContentHash.of("A", null)).isNotEqualTo(ContentHash.of("A", "-"));
        assertThat(ContentHash.of("A", null)).isNotEqualTo(ContentHash.of("A"));
    }
}
