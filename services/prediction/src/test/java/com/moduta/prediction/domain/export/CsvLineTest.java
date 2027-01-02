package com.moduta.prediction.domain.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CsvLineTest {

    @Test
    @DisplayName("F-PRD-08 시각은 한국 시각의 초까지, 없는 값은 빈 칸, 큰 수도 지수 없이 적는다(API 명세서 3.4)")
    void writesValues() {
        assertThat(CsvLine.of(
                        OffsetDateTime.parse("2026-12-17T23:10:00.5Z"),
                        null,
                        true,
                        3,
                        new BigDecimal("100.0000").stripTrailingZeros()))
                .isEqualTo("2026-12-18T08:10:00+09:00,,true,3,100");
    }

    @Test
    @DisplayName("F-PRD-08 쉼표, 큰따옴표, 줄바꿈이 든 값만 큰따옴표로 감싼다(RFC 4180)")
    void quotes() {
        assertThat(CsvLine.of("가 나", "a,b", "a\"b", "a\nb", "a\rb"))
                .isEqualTo("가 나,\"a,b\",\"a\"\"b\",\"a\nb\",\"a\rb\"");
    }
}
