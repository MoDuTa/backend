package com.moduta.prediction.domain.export;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.jspecify.annotations.Nullable;

/** CSV 한 줄. 값의 표기는 AI팀과 정한다(API 명세서 3.4, 안). */
public final class CsvLine {

    private static final ZoneOffset KOREA = ZoneOffset.ofHours(9);

    /** 초까지만 적는다. 소수 초가 있는 줄과 없는 줄이 섞이면 읽는 쪽이 한 형식으로 읽지 못한다 */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

    private CsvLine() {}

    /** 없는 값은 빈 칸으로 적는다. */
    public static String of(@Nullable Object... values) {
        StringBuilder line = new StringBuilder();
        for (int index = 0; index < values.length; index++) {
            if (index > 0) {
                line.append(',');
            }
            line.append(cell(values[index]));
        }
        return line.toString();
    }

    private static String cell(@Nullable Object value) {
        return switch (value) {
            case null -> "";
            case OffsetDateTime time -> TIME.format(time.withOffsetSameInstant(KOREA));
            case BigDecimal number -> number.toPlainString();
            case String text -> quote(text);
            default -> value.toString();
        };
    }

    /** RFC 4180 */
    private static String quote(String text) {
        boolean isPlain = text.chars().noneMatch(c -> c == ',' || c == '"' || c == '\n' || c == '\r');
        return isPlain ? text : '"' + text.replace("\"", "\"\"") + '"';
    }
}
